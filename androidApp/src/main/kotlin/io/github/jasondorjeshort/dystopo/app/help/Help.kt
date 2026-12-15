package io.github.jasondorjeshort.dystopo.app.help

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.areas.AREAS_HELP
import io.github.jasondorjeshort.dystopo.app.firstrun.DIRECT_SOURCES_HELP
import io.github.jasondorjeshort.dystopo.app.nav.NAV_HELP
import io.github.jasondorjeshort.dystopo.app.options.MAP_OPTIONS_HELP
import io.github.jasondorjeshort.dystopo.app.settings.SETTINGS_HELP
import io.github.jasondorjeshort.dystopo.app.storage.STORAGE_HELP
import io.github.jasondorjeshort.dystopo.app.tracking.LONG_PRESS_HELP
import io.github.jasondorjeshort.dystopo.app.tracking.TRACK_BAR_HELP
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.app.objectStateMapOf
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T109: one help pop-up's text. [key] is what the control's [HelpIcon] names; [title] heads the pop-up and is the
 * icon's spoken label ("Help: <title>"); [placed] says where the icon is, the way a user gets there ("Settings › Map
 * options › Hillshade"; `GET /help` output only; T115: in the `Screen › Section` form of messages, which `HelpRegistryTest`
 * checks against [io.github.jasondorjeshort.dystopo.app.firstrun.Screens] now that the settings groups are sections there);
 * [needs] names the state the icon is drawn in when it is not always there ("hillshade on"); [show] brings its screen up for
 * `POST /help/open` (main thread). The text is one short paragraph in the user's units: a distance in it goes through
 * [io.github.jasondorjeshort.dystopo.render.UnitFormat] with the units [text] is given.
 *
 * Each screen declares its texts in a list next to the controls that show them (the same file, `HelpRegistryTest`
 * checks it), so a removed control takes its text with it; [HelpRegistry] only gathers the lists.
 *
 * T503: [keywords], the few words a user may type for a control whose title and text say it otherwise ("GPS" for the
 * Horizon view's satellites, "font" for Text size); search in Settings ranks them after the title, before the text.
 */
class HelpText(
    val key: String,
    val title: String,
    val placed: String,
    val needs: String? = null,
    val show: () -> Unit = {},
    val keywords: List<String> = emptyList(),
    private val body: (ContourUnits) -> String,
) {
    fun text(units: ContourUnits): String = body(units)
}

/**
 * T109: every help text of the app, gathered from the screens' lists (Map options, Settings, Settings › Sources'
 * direct rows, Offline areas, the track bar, the long-press card; T115: the Storage screen; T122: the navigation card).
 * `GET /help` lists them.
 */
object HelpRegistry {
    val all: List<HelpText> by lazy {
        MAP_OPTIONS_HELP + SETTINGS_HELP + DIRECT_SOURCES_HELP + AREAS_HELP + TRACK_BAR_HELP + LONG_PRESS_HELP + STORAGE_HELP + // T115: Storage
            NAV_HELP + // T122: the navigation card
            io.github.jasondorjeshort.dystopo.app.readout.PRESSURE_CARD_HELP + // T196: the pressure warning card's way down
            // T210: the glance view
            io.github.jasondorjeshort.dystopo.app.readout.GLANCE_HELP +
            // end T210
            // T209: the route card's start-time line.
            io.github.jasondorjeshort.dystopo.app.routing.BEST_START_HELP +
            // end T209
            // T213: the long-press card's lines on a stretch the tracks leave the trail.
            io.github.jasondorjeshort.dystopo.app.divergence.DIVERGENCE_HELP +
            // end T213
            // T251: the marks on the map, beside the long-press card's line on the position marker.
            io.github.jasondorjeshort.dystopo.app.tracking.MAP_MARKS_HELP +
            // end T251
            // T252: the recording panel's turn-back chip.
            io.github.jasondorjeshort.dystopo.app.tracking.TURN_BACK_HELP +
            // end T252
            // T260: the gaps a track's dashed line bridges, beside the statistics lines.
            io.github.jasondorjeshort.dystopo.app.tracking.TRACK_GAPS_HELP +
            // end T260
            // T255: what search and routes need, beside the search box's line over a view with map tiles only.
            io.github.jasondorjeshort.dystopo.app.search.SEARCH_COVERAGE_HELP +
            // end T255
            // T262: the Tracks and routes screen.
            io.github.jasondorjeshort.dystopo.app.tracks.TRACKS_LIST_HELP +
            // end T262
            // T276: the route card's Walk and Hike chips.
            io.github.jasondorjeshort.dystopo.app.routing.ROUTE_KIND_HELP +
            // end T276
            // T277: the track profile's Close, swipe and Back.
            io.github.jasondorjeshort.dystopo.app.tracking.TRACK_PROFILE_HELP +
            // end T277
            // T278: the route card's Trip details row.
            io.github.jasondorjeshort.dystopo.app.routing.TRIP_DETAILS_HELP +
            // end T278
            // T263: the activity chip's picker.
            io.github.jasondorjeshort.dystopo.app.tracking.ACTIVITY_HELP +
            // end T263
            io.github.jasondorjeshort.dystopo.app.gnss.GNSS_HELP + // T307: the satellites
            io.github.jasondorjeshort.dystopo.app.horizon.HORIZON_HELP + // T308: the Horizon view
            io.github.jasondorjeshort.dystopo.app.panorama.PANORAMA_HELP + // T326: the Panorama view
            // T311: the Flights card
            io.github.jasondorjeshort.dystopo.app.aircraft.AIRCRAFT_HELP +
            // end T311
            // T333: the recording panel's weak-signal line.
            io.github.jasondorjeshort.dystopo.app.tracking.WEAK_SIGNAL_HELP +
            // end T333
            // T342: an offline map's "Use on this phone".
            io.github.jasondorjeshort.dystopo.app.areas.USE_ON_PHONE_HELP +
            // end T342
            // T344: the List view, and the three sections' texts that moved there from the Panorama's pane.
            io.github.jasondorjeshort.dystopo.app.skylist.SKY_LIST_HELP +
            // end T344
            // T360: the coverage panel in the status chip's card.
            io.github.jasondorjeshort.dystopo.app.online.CoveragePanel.COVERAGE_HELP
            // end T360
    }

    fun byKey(key: String): HelpText? = all.firstOrNull { it.key == key }

    /** `GET /help`: each key with its title, text in [units], where it is placed, and whether its icon is on screen now. */
    fun json(units: ContourUnits): Map<String, Any?> = linkedMapOf(
        "units" to units.name.lowercase(),
        "open" to HelpUi.openKey,
        "count" to all.size,
        "help" to all.map { h ->
            linkedMapOf(
                "key" to h.key, "title" to h.title, "text" to h.text(units), "placed" to h.placed, "needs" to h.needs,
                "onScreen" to (h.key in HelpUi.anchors), "iconPx" to HelpUi.anchors[h.key]?.json(),
            )
        },
    )
}

/**
 * T122: where the help pop-up goes and at what text scale (pure, `PopupPlaceTest`). Beside its icon at the system's
 * font scale when the text fits there (below first, then above); else on the larger side with the text a step
 * ([STEP]) smaller at a time, down to [MIN_TEXT_SCALE] of the font scale (never below 1.0), until it fits; else at that
 * floor, scrolling. Never over the icon: at font scale 2.0 two texts used to cover theirs (T115). `centre` with no icon.
 */
data class PopupPlace(val side: String, val textScale: Float, val fits: Boolean) {
    companion object {
        const val STEP = 0.1f
        const val MIN_TEXT_SCALE = 0.75f

        /** [need] gives the bubble's height in px at a text scale; [below] and [above] are the room on each side. */
        fun choose(hasIcon: Boolean, below: Int, above: Int, fontScale: Float, need: (Float) -> Int): PopupPlace {
            if (!hasIcon) return PopupPlace("centre", fontScale, true)
            val full = need(fontScale)
            if (full <= below) return PopupPlace("below", fontScale, true)
            if (full <= above) return PopupPlace("above", fontScale, true)
            val side = if (below >= above) "below" else "above"
            val room = maxOf(below, above)
            val floor = maxOf(minOf(1f, fontScale), fontScale * MIN_TEXT_SCALE)
            var s = fontScale
            while (s - STEP >= floor - 1e-4f) {
                s = Math.round((s - STEP) * 100f) / 100f
                if (need(s) <= room) return PopupPlace(side, s, true)
            }
            val last = Math.round(floor * 100f) / 100f
            return PopupPlace(side, last, need(last) <= room)
        }
    }
}

/** A rectangle in window pixels (the app's content view), as the icons and the pop-up report it. */
data class PxRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    fun json(): List<Int> = listOf(left, top, right, bottom)
    fun overlaps(o: PxRect): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * T109: which help pop-up is open ([openKey], null for none) and where every help icon on screen is ([anchors],
 * by key, in window pixels; an icon adds itself while it is composed). [popup] is where the open pop-up was last
 * laid out, with whether its text fitted, for `POST /help/open`. Compose state, written on the main thread.
 */
object HelpUi {
    var openKey by objectStateOf<String?>(null)
        private set

    val anchors = objectStateMapOf<String, PxRect>()

    /** How the open pop-up was last laid out: its bounds, the window, whether it fits inside and its text is whole. */
    @Volatile var popup: Map<String, Any?>? = null
        internal set

    /** Opens so far; Compose state (T122: an icon scrolls itself into view again on each open of its key). */
    var opened by objectStateOf(0)
        private set

    fun open(key: String) {
        popup = null
        openKey = key
        opened++
    }

    fun close() {
        openKey = null
        popup = null
    }

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * T122: closes [key]'s pop-up unless its icon is composed again within [BACK_MS] (main thread): a lazy list disposes
     * a row and composes it again while it scrolls, and the pop-up opened for that row used to close on the way.
     */
    fun closeUnlessBack(key: String) {
        main.postDelayed({ if (openKey == key && key !in anchors) close() }, BACK_MS)
    }

    const val BACK_MS = 300L
}
