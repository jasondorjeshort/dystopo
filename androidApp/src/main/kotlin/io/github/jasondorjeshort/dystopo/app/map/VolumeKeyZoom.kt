package io.github.jasondorjeshort.dystopo.app.map

import io.github.jasondorjeshort.dystopo.horizon.SkyView

/**
 * T471 (the idea of 2026-12-07, glove mode): the volume keys zoom the map. With "Volume keys zoom the map" on (Settings ›
 * Map options, [io.github.jasondorjeshort.dystopo.app.AppSettings.VOLUME_KEYS_ZOOM], off by default: an opt-in that takes
 * over system keys) and the map view in front, volume up zooms in one zoom level and volume down one level out, through
 * the camera's ease ([EASE_MS], MapLibre's own double-tap ease), about the map's centre as a pinch is; a held key repeats
 * at the system's key-repeat rate, each repeat one more level from where the last one was going ([target]); the key is
 * consumed (its up too), so the volume does not change. Navigating with spoken cues the keys still zoom while the map is
 * in front (the help text says the volume is then changed from the system's panel or another view). On the Horizon,
 * Panorama and List views, and with Settings or any sheet over the map, the keys change the volume as before.
 *
 * A sheet is a screen that stands over the map and takes it out of reach: Storage, Sync status, Offline maps (the pack
 * list and the area picker), Share and its QR scanner, Tracks and routes, the glance view and an open help pop-up.
 * Cards on the map (the route, trip, navigation and long-press cards, the flight card, the track bar and the track's
 * profile) leave the map in front, so the keys zoom under them.
 *
 * [decide] and [target] are pure (`VolumeKeyZoomTest`); [onKey] (MainActivity's onKeyDown and onKeyUp, main thread) reads the
 * setting and what is in front ([front]) and moves the camera.
 */
object VolumeKeyZoom {
    /** `android.view.KeyEvent.KEYCODE_VOLUME_UP` and `KEYCODE_VOLUME_DOWN` (the values the framework fixes). */
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25

    /** The camera's ease for one level (ms): MapLibre's own animation length for its zoom gestures. */
    const val EASE_MS = 300

    /** What stands in front when a key comes: the view ([SkyView.MAP] for the map), Settings open, another sheet open. */
    data class Front(val view: SkyView, val settingsOpen: Boolean, val sheetOpen: Boolean)

    /** Why a key zooms ([ZOOM]) or is left to the system (every other). */
    enum class Why(val key: String) { ZOOM("zoom"), NOT_VOLUME("notVolume"), OFF("off"), SKY_VIEW("skyView"), SETTINGS("settings"), SHEET("sheet") }

    /** [step] +1 (in), -1 (out) or 0 (the key is the system's), with [why]. */
    data class Decision(val step: Int, val why: Why)

    /** What a key down with [keyCode] does, the setting [on] and [front] what is in front. */
    fun decide(on: Boolean, keyCode: Int, front: Front): Decision {
        val step = when (keyCode) {
            KEYCODE_VOLUME_UP -> 1
            KEYCODE_VOLUME_DOWN -> -1
            else -> return Decision(0, Why.NOT_VOLUME)
        }
        return when {
            !on -> Decision(0, Why.OFF)
            front.view != SkyView.MAP -> Decision(0, Why.SKY_VIEW)
            front.settingsOpen -> Decision(0, Why.SETTINGS)
            front.sheetOpen -> Decision(0, Why.SHEET)
            else -> Decision(step, Why.ZOOM)
        }
    }

    /**
     * The zoom one [step] goes to: from [pending] (where an ease of ours in flight is going, so a held key's repeats add a
     * level each) or else [current], kept within [min] and [max].
     */
    fun target(current: Double, pending: Double?, step: Int, min: Double, max: Double): Double =
        ((pending ?: current) + step).coerceIn(min, max)

    // ---- the phone side (main thread) ----

    private var pending: Double? = null
    private var seq = 0L
    private val consumed = HashSet<Int>()

    /** The last decision and how many levels the keys have zoomed since launch (logcat only; no route). */
    @Volatile var last: Decision? = null
        private set
    @Volatile var zooms = 0
        private set

    /** What is in front now (main thread: Compose state of the sky views, Settings and the sheets). */
    fun front(): Front = Front(
        view = if (io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi.open) io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi.view else SkyView.MAP,
        settingsOpen = io.github.jasondorjeshort.dystopo.app.SettingsUi.visible || io.github.jasondorjeshort.dystopo.app.SettingsUi.behind, // T470: or waiting behind a screen it opened
        sheetOpen = io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible ||
            io.github.jasondorjeshort.dystopo.app.sync.SyncUi.visible ||
            io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen ||
            io.github.jasondorjeshort.dystopo.app.share.ShareUi.visible ||
            io.github.jasondorjeshort.dystopo.app.share.ScanUi.visible ||
            io.github.jasondorjeshort.dystopo.app.tracks.TracksUi.open ||
            io.github.jasondorjeshort.dystopo.app.readout.Glance.open ||
            io.github.jasondorjeshort.dystopo.app.help.HelpUi.openKey != null,
    )

    /**
     * MainActivity's onKeyDown and onKeyUp (main thread): true when the key is ours and consumed. A volume key down that [decide]
     * gives a step zooms; its up (and repeats) are consumed with it, so nothing reaches the system's volume.
     */
    fun onKey(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KEYCODE_VOLUME_UP && code != KEYCODE_VOLUME_DOWN) return false
        return when (event.action) {
            android.view.KeyEvent.ACTION_DOWN -> {
                val d = decide(io.github.jasondorjeshort.dystopo.app.AppSettings.VOLUME_KEYS_ZOOM.value, code, runCatching { front() }.getOrElse { Front(SkyView.MAP, true, true) })
                last = d
                if (d.step == 0) {
                    consumed.remove(code)
                    false
                } else {
                    consumed.add(code)
                    zoom(d.step)
                    true
                }
            }
            android.view.KeyEvent.ACTION_UP -> consumed.remove(code)
            else -> code in consumed
        }
    }

    private fun zoom(step: Int) {
        val app = io.github.jasondorjeshort.dystopo.app.DystopoApp.instance
        val m = app.map.map ?: return
        val to = target(m.cameraPosition.zoom, pending, step, m.minZoomLevel, m.maxZoomLevel)
        pending = to
        val mine = ++seq
        app.map.noteCameraMove()
        zooms++
        m.easeCamera(org.maplibre.android.camera.CameraUpdateFactory.zoomTo(to), EASE_MS, object : org.maplibre.android.maps.MapLibreMap.CancelableCallback {
            override fun onFinish() { if (mine == seq) pending = null }
            override fun onCancel() { if (mine == seq) pending = null }
        })
    }
}
