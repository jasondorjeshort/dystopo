package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.ViewEvent
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationRule
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import io.github.jasondorjeshort.dystopo.horizon.ViewVia

/**
 * T510: the one holder of where the sky views look from (the owner, 2026-12-13): a [ViewLocationSource] as Compose state, `Here`
 * (the default: the views and the map's mark follow the fix) or `At` a fixed place. `HorizonUi.point` reads it (its readers
 * in the Horizon view, the Panorama and the List unchanged). Written only through [set] and [release], main thread.
 *
 * The lifetime is `ViewLocationRule.after`'s: the place outlives the view (the switch's "Map" and system Back keep it, so the map
 * marks it, `ViewLocationOverlay`, and the switch with nothing selected reopens there); "Back to here" (in a view or on the
 * mark's card) and an opening at the fix let it go. Held in memory only: a process death or restart returns to the fix.
 * Never let go by itself (no timer, no distance; the owner's choice).
 *
 * Later sources feed this holder as further `ViewLocationSource` cases, not as new holders: hop history (a stack of `At`), a typed
 * position, a flight, a route scrub (the ideas of 2026-11-20 and 2026-12-01).
 */
object ViewLocationHolder {
    /** Where the views look from. */
    var source by objectStateOf<ViewLocationSource>(ViewLocationSource.Here)
        private set

    /** The chosen point (null: the fix), as `HorizonUi.point` reads it. */
    val point: HorizonPoint? get() = ViewLocationRule.point(source)

    /**
     * The search marker's count of shown results when the place was last set ([io.github.jasondorjeshort.dystopo.app.search.SearchMarker.shows]):
     * a result shown after it is newer than the kept place and wins the switch (`HorizonPlace.switchFrom`'s `searchNewer`).
     */
    @Volatile var keptAtSearch = 0L
        private set

    /** What last changed the place (`set:<via>`, `release:<why>`), and how often, for `GET /horizon` `marker`. */
    @Volatile var lastChange: String? = null
        private set
    @Volatile var changes = 0L
        private set

    /**
     * Stands the views at [p], chosen [via] one of the ways in: stored as `Here` when it lies within `HorizonPlace.HERE_M` of
     * the fix with no height of its own (`ViewLocationRule.chosen`). Main thread.
     */
    fun set(p: HorizonPoint, via: ViewVia) {
        val fix = Gnss.position()
        source = ViewLocationRule.chosen(p, via, fix?.latitude, fix?.longitude)
        keptAtSearch = io.github.jasondorjeshort.dystopo.app.search.SearchMarker.shows
        changed("set:${via.key}")
    }

    /** The views back at the fix ("Back to here", an opening at the fix, debug `open=0`). Main thread. */
    fun release(event: ViewEvent) {
        val next = ViewLocationRule.after(source, event)
        if (next == source) return
        source = next
        changed("release:${event.name.lowercase()}")
    }

    /** The chosen point's altitude changed in place (debug `altM=`), its way in kept. Main thread. */
    fun setAltitude(altM: Double?) {
        val s = source as? ViewLocationSource.At ?: return
        source = s.copy(point = s.point.copy(altM = altM))
        changed("altitude")
    }

    private fun changed(why: String) {
        lastChange = why
        changes++
        ViewLocationOverlay.refresh()
    }

    /** Makes the Compose state on the main thread (with `HorizonUi.prepare`). */
    fun prepare() {
        source
    }
}
