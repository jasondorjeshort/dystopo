package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.ServedTiles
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
        val source = sourceFor(SOURCE_ID, def) ?: return mapOf("skipped" to "no tile URL")
        val users = style.layers.withIndex().filter { sourceOf(it.value) == SOURCE_ID }
        val at = ServedTiles.clock()
        for ((_, layer) in users) style.removeLayer(layer)
        style.removeSource(SOURCE_ID)
        style.addSource(source)
        for ((index, layer) in users) style.addLayerAt(layer, index)
        OnlineService.get().servedTiles.madeAgain(listOf(SOURCE_ID), at) // T602
        return mapOf("layers" to users.size, "url" to DemSourceRefresh.urlOf(def))
    }

    /** The vector source [def] defines, under [id]; null when it has no tile URL. */
    internal fun sourceFor(id: String, def: Map<String, Any?>): VectorSource? {
        val url = (def["tiles"] as? List<*>)?.firstOrNull() as? String ?: return null
        return VectorSource(id, TileSet("2.2.0", url).apply {
            (def["minzoom"] as? Number)?.let { setMinZoom(it.toFloat()) }
            (def["maxzoom"] as? Number)?.let { setMaxZoom(it.toFloat()) }
            (def["attribution"] as? String)?.takeIf { it.isNotEmpty() }?.let { attribution = it }
            another(this)
        })
    }
}

/**
 * T565b: [OsmSourceRefresh.refresh] with no blank map, and the shown position never standing still for more than about a second.
 * MapLibre drops a source's tiles as it is replaced, and the roads, water and labels were gone for one to several seconds until
 * they were read again (seen on the emulator with a download running). So, on the UI thread: (1) the tiles are loaded [AHEAD] of
 * the change, by a second source at the same address that one line layer too faint to see reads: the map stays as it is, the
 * position moves on, and what changed is in MapLibre's store when this ends; (2) the map's last frame is laid over it and the source
 * replaced, its tiles read from the store; (3) the frame goes when the map is idle again (at most [WAIT_MS]), the camera starts to
 * move, or a newer position has come and the frame's is [STILL_MS] old. While the position moves, (2) starts right after a fix, so
 * that a fix a second leaves nearly all of a second. How often: [VectorRedraw]. (The elevation's way, hidden copies of its layers,
 * would be 62 layers here, their opacities expressions.) Main thread but [start].
 */
object CoveredOsmRefresh {
    const val AHEAD = "osm~next"
    private const val STYLE_CHANGED = "style changed"
    private const val WAIT_MS = 10_000L
    private const val SNAPSHOT_MS = 2_000L
    private const val LOOK_MS = 50L
    private const val SETTLE_MS = 300L
    private const val STILL_MS = 900L
    private const val FIX_WAIT_MS = 1_500L

    /** From [start] until the map is whole again; the elevation's refresh waits for it ([BehindRefresh]). */
    @Volatile var running = false
        private set

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private fun now() = android.os.SystemClock.elapsedRealtime()

    /** Looks every [LOOK_MS] until [step] says it is done, or throws ([Steps]). */
    private fun look(steps: Steps, step: () -> Boolean) {
        main.postDelayed(object : Runnable {
            override fun run() { if (!steps.step(step)) main.postDelayed(this, LOOK_MS) }
        }, LOOK_MS)
    }

    /** Replaces the vector source with the one [styleJson] defines, behind the last frame; [done] gets the record. */
    fun start(app: io.github.jasondorjeshort.dystopo.app.DystopoApp, styleJson: String, done: (Map<String, Any?>) -> Unit) {
        running = true
        val steps = Steps {
            running = false
            OnlineService.get().servedTiles.aheadOver(OsmSourceRefresh.SOURCE_ID) // T568: replaced or given up
            done(it)
        }
        main.post { steps.step { begin(app, styleJson, steps); true } }
    }

    private fun begin(app: io.github.jasondorjeshort.dystopo.app.DystopoApp, styleJson: String, steps: Steps) {
        val map = app.map.map
        val view = app.map.mapView
        val style = map?.style
        fun skip(why: String) = steps.end(mapOf("skipped" to why))
        if (map == null || view == null || style == null) return skip("no map")
        if (!style.isFullyLoaded) return skip(OsmSourceRefresh.STYLE_LOADING)
        val from = now()
        OnlineService.get().servedTiles.loadingAhead(OsmSourceRefresh.SOURCE_ID) // T568
        val ahead = runCatching { loadAhead(style, styleJson) }.getOrDefault(false)
        fun changed() = app.map.map?.style !== style || !style.isFullyLoaded
        look(steps) {
            val waited = now() - from
            if (!changed() && ahead && waited < WAIT_MS && (waited < SETTLE_MS || !app.map.mapLibreIdle)) return@look false
            if (ahead) runCatching { style.removeLayer(AHEAD); style.removeSource(AHEAD) }
            if (changed()) { skip(STYLE_CHANGED); return@look true }
            val loaded = now() - from
            // The position moves: just after a fix, so the next one is the longest away.
            val moved = app.map.puckMovedAt
            val asked = now()
            look(steps) {
                val go = !app.map.movingInView() || app.map.puckMovedAt != moved || now() - asked >= FIX_WAIT_MS
                if (go) cover(app, map, view, style, styleJson, mapOf("aheadMs" to loaded), steps)
                go
            }
            true
        }
    }

    /** Step 1: the second source and the layer that has MapLibre load it. */
    private fun loadAhead(style: Style, styleJson: String): Boolean {
        val source = OsmSourceRefresh.osmSource(styleJson)?.let { OsmSourceRefresh.sourceFor(AHEAD, it) } ?: return false
        style.getLayer(AHEAD)?.let { style.removeLayer(it) }
        style.getSource(AHEAD)?.let { style.removeSource(it) }
        style.addSource(source)
        // Not 0: MapLibre loads no tiles for a layer it does not draw ([SeamlessDemRefresh]).
        style.addLayer(LineLayer(AHEAD, AHEAD).apply {
            setSourceLayer("transportation")
            setProperties(org.maplibre.android.style.layers.PropertyFactory.lineOpacity(0.004f), org.maplibre.android.style.layers.PropertyFactory.lineWidth(0.1f))
        })
        return true
    }

    private fun cover(app: io.github.jasondorjeshort.dystopo.app.DystopoApp, map: org.maplibre.android.maps.MapLibreMap, view: org.maplibre.android.maps.MapView, style: Style, styleJson: String, before: Map<String, Any?>, steps: Steps) {
        var begun = false
        val shownAt = app.map.puckMovedAt // since when the frame's position is shown
        val asked = now()
        fun go(frame: android.graphics.Bitmap?) { // null: the map gave no frame (in the background): nobody sees it
            if (begun) return
            begun = true
            val t0 = now()
            val cover = frame?.let { android.widget.ImageView(view.context).apply { setImageBitmap(it); scaleType = android.widget.ImageView.ScaleType.FIT_XY } }
            cover?.let { view.addView(it, minOf(1, view.childCount)) } // above the map's surface, under all else
            val record = LinkedHashMap(before + ("frameMs" to t0 - asked) + runCatching { OsmSourceRefresh.refresh(style, styleJson) }.getOrElse { mapOf("skipped" to "error: ${it.message}") })
            var ended = false
            var newer = 0L // when a newer position came, under the frame
            lateinit var moved: org.maplibre.android.maps.MapLibreMap.OnCameraMoveListener
            fun end(why: String) {
                if (ended) return
                ended = true
                record += mapOf("covered" to (cover != null), "ended" to why, "ms" to now() - t0, "positionHeldMs" to if (newer > 0 && cover != null) now() - shownAt else 0L)
                // On the main thread, from the map's own listener too: nothing is thrown on, and a frame that could not be taken off is not seen.
                eachOf(
                    { cover?.let { view.removeView(it) } },
                    { cover?.takeIf { it.parent != null }?.let { it.visibility = android.view.View.GONE; it.setImageDrawable(null) } },
                    { map.removeOnCameraMoveListener(moved) },
                )?.let { record["skipped"] = "error: ${it.message}" }
            }
            moved = org.maplibre.android.maps.MapLibreMap.OnCameraMoveListener { end("camera moved") }
            try { map.addOnCameraMoveListener(moved) } catch (e: Throwable) { end("error"); throw e }
            look(steps) {
                val waited = now() - t0
                if (newer == 0L && app.map.puckMovedAt > shownAt) newer = now()
                val idle = waited >= SETTLE_MS && app.map.mapLibreIdle
                when {
                    app.map.map?.style !== style -> end(STYLE_CHANGED)
                    idle -> end("idle")
                    waited >= WAIT_MS -> end("waited")
                    newer > 0 && now() - shownAt >= STILL_MS -> end("position")
                }
                val over = idle || waited >= WAIT_MS || app.map.map?.style !== style
                if (over) { // the map is whole: `blankMs` of it were seen without the frame
                    steps.end(record + ("idleMs" to waited) + ("blankMs" to waited - (record["ms"] as Long)))
                }
                over
            }
        }
        app.map.shownFrame { frame -> steps.step { go(frame); true } }
        main.postDelayed({ steps.step { go(null); true } }, SNAPSHOT_MS)
    }
}

/**
 * T602: a refresh done step by step on the main thread. [done] gets its record once, the first [end]'s; a [step] that throws
 * ends it too, so that nothing waits for a refresh that is no longer under way ([CoveredOsmRefresh.running]).
 */
internal class Steps(private val done: (Map<String, Any?>) -> Unit) {
    private var ended = false

    fun end(record: Map<String, Any?>) {
        if (ended) return
        ended = true
        done(record)
    }

    /** What [step] says: true, no more of it is to come; true as well when it threw. */
    fun step(step: () -> Boolean): Boolean = try { step() } catch (e: Throwable) {
        end(mapOf("skipped" to "error: ${e.javaClass.simpleName}: ${e.message}"))
        true
    }
}

/** Runs every one of [steps], whatever those before it threw; the first failure, or null. */
internal fun eachOf(vararg steps: () -> Unit): Throwable? {
    var first: Throwable? = null
    for (s in steps) runCatching(s).onFailure { if (first == null) first = it }
    return first
}

/**
 * T565b: when a redraw that was skipped or failed is asked for again. [ServedTiles.stale] tells of a changed tile once, so none may
 * be lost: after every skip, whatever its reason, [FIRST_MS] later, twice as long after each further one, at most [MOST_MS].
 * Thread-safe, tested.
 */
class RedrawRetry {
    private var skips = 0
    private var at = Long.MIN_VALUE

    @Synchronized
    fun due(now: Long): Boolean = now >= at

    /** A redraw ended at [now], [skipped] (its reason) or null; true where it is wanted again. */
    @Synchronized
    fun ended(skipped: Any?, now: Long): Boolean {
        if (skipped == null) {
            skips = 0
            at = Long.MIN_VALUE
            return false
        }
        at = now + minOf(MOST_MS, FIRST_MS shl minOf(skips++, 5))
        return true
    }

    companion object {
        const val FIRST_MS = 2_000L
        const val MOST_MS = 60_000L
    }
}

/**
 * T565b: how often the vector source is replaced for tiles another copy answers now. The elevation's refresh can be seen by
 * nobody; this one lays a frame over the map ([CoveredOsmRefresh]), so while the position moves in the view and a download still
 * runs there it is done once in [MOVING_MS] and at the download's end. Pure, tested.
 */
object VectorRedraw {
    const val MOVING_MS = 60_000L

    fun due(now: Long, last: Long, moving: Boolean, downloading: Boolean): Boolean = !moving || !downloading || now - last >= MOVING_MS
}
