package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.horizon.SkyView

/**
 * T534 (the owner, 2026-12-22): a sky view opened again after a move is empty until the land is swept for the place it stands
 * at; the last place's land, names and water never stand in. What stood in while the view stayed open still does: only a
 * horizon asked for or drawn since the view's last opening may ([drew]). No Android here: the unit tests load it.
 */
object SkyOpening {
    /** When the Horizon view was last opened (`elapsedRealtime`, ms). */
    @Volatile var horizonMs = 0L
        private set

    private var last: SkyView? = null

    /**
     * Sky view [view] came on screen at [nowMs] (main thread); whether it follows its place afresh. The Panorama and the List
     * draw one place (`PanoramaData`), so going from the one to the other goes on following it.
     */
    fun opened(view: SkyView, nowMs: Long): Boolean {
        val goesOn = view != SkyView.HORIZON && last != null && last != SkyView.HORIZON
        last = view
        if (view == SkyView.HORIZON) horizonMs = nowMs
        return !goesOn
    }

    /** The sky views closed (main thread). */
    fun closed() {
        last = null
    }

    /** Whether [h] was asked for or drawn since the Horizon view's last opening: it, its names and its water may stand in. */
    fun drew(h: Gnss.HorizonState): Boolean = h.seenMs >= horizonMs
}
