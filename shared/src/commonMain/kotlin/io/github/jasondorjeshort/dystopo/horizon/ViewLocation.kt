package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.gpx.TrackStats

/**
 * T510: how a fixed place became the sky views' ([ViewLocationSource.At]); [key] as `GET /horizon` `marker.via` reports it: the
 * long-press card's "Sky from here" (or the switch with the card open), a search result's marker through the switch, a
 * picked peak's "View from here", the switch reopening at the kept place, a debug route.
 */
enum class ViewVia(val key: String) { LONG_PRESS("longPress"), SEARCH("search"), PEAK("peak"), KEPT("kept"), DEBUG("debug") }

/**
 * T510: where the sky views (Horizon, Panorama, List) look from, and so where the map's current-view mark stands: a closed
 * type, so each later source is a further case, not a new holder (the app's one holder is `app/horizon/ViewLocationHolder.kt`).
 *
 * - [Here], the default: the views and the mark follow the phone's fix as it moves (the owner, 2026-12-13: "When we are on
 *   'here' it's going to follow us when we move, right?").
 * - [At]: a fixed place, chosen [via] one of the ways in.
 *
 * Later cases (not built): a point moving along a route or a recorded flight under a cursor (`Along(track, cursor)`: the
 * mark at the cursor, a height from the track), a live flight (`Aboard(hex)`: the aircraft's position, height and course,
 * the first source with a facing of its own), a typed position (an [At] with a `typed` via).
 */
sealed interface ViewLocationSource {
    /** `here` or `at`, as `GET /horizon` `marker.source` reports it. */
    val key: String

    data object Here : ViewLocationSource {
        override val key = "here"
    }

    data class At(val point: HorizonPoint, val via: ViewVia) : ViewLocationSource {
        override val key = "at"
    }
}

/** T510: where the current-view mark stands ([ViewLocationRule.mark]): at [lat], [lon]; [atFix] when the source is [ViewLocationSource.Here]. */
data class ViewLocationMark(val lat: Double, val lon: Double, val atFix: Boolean, val source: String, val via: String?)

/** T510: what happens to the views' place ([ViewLocationRule.after]). */
enum class ViewEvent {
    /** The switch's "Map": the place is kept (the owner, 2026-12-13). */
    SWITCH_TO_MAP,

    /** System Back in a sky view: to the map, the place kept (the owner, 2026-12-13). */
    SYSTEM_BACK,

    /** "Back to here", in a view or on the mark's card: the place let go. */
    BACK_TO_HERE,

    /** An opening at the fix: the Settings row, the weak-signal line, the help's `show`, debug `open=1`. */
    OPEN_AT_FIX,

    /** Debug `open=0`: closes and lets go, so a tour step starts clean. */
    DEBUG_CLOSE,
}

/**
 * T510: the current view's place and its lifetime, pure (`ViewLocationTest`). A kept place is never let go by itself (no timer,
 * no distance): only by "Back to here", an opening at the fix, or the process ending (it is held in memory only).
 */
object ViewLocationRule {
    /**
     * The source a place [point] chosen [via] one of the ways in is stored as, with the fix at [fixLat], [fixLon] (null without
     * one): within [HorizonPlace.HERE_M] of the fix and with no height of its own (no tagged height, no altitude) it is the fix
     * itself, [ViewLocationSource.Here], so a point picked where you stand follows you instead of staying behind; else [ViewLocationSource.At].
     */
    fun chosen(point: HorizonPoint, via: ViewVia, fixLat: Double?, fixLon: Double?): ViewLocationSource {
        val ownHeight = point.tagM != null || point.altM != null
        if (!ownHeight && fixLat != null && fixLon != null && TrackStats.distanceM(fixLat, fixLon, point.lat, point.lon) <= HorizonPlace.HERE_M) return ViewLocationSource.Here
        return ViewLocationSource.At(point, via)
    }

    /** The point a source stands on (null: the fix), as `HorizonUi.point` reads it. */
    fun point(source: ViewLocationSource): HorizonPoint? = (source as? ViewLocationSource.At)?.point

    /** Where the mark stands for [source] with the fix at [fixLat], [fixLon]: [ViewLocationSource.Here] on the fix (none without one), [ViewLocationSource.At] at its point. */
    fun mark(source: ViewLocationSource, fixLat: Double?, fixLon: Double?): ViewLocationMark? = when (source) {
        ViewLocationSource.Here -> if (fixLat != null && fixLon != null) ViewLocationMark(fixLat, fixLon, true, source.key, null) else null
        is ViewLocationSource.At -> ViewLocationMark(source.point.lat, source.point.lon, false, source.key, source.via.key)
    }

    /** The source after [event]: kept on the way back to the map, let go by "Back to here" and by an opening at the fix. */
    fun after(source: ViewLocationSource, event: ViewEvent): ViewLocationSource = when (event) {
        ViewEvent.SWITCH_TO_MAP, ViewEvent.SYSTEM_BACK -> source
        ViewEvent.BACK_TO_HERE, ViewEvent.OPEN_AT_FIX, ViewEvent.DEBUG_CLOSE -> ViewLocationSource.Here
    }
}
