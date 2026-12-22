package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.SkyView

/**
 * T534 (the owner, 2026-12-22): a sky view opened again after a move is empty until the land is swept for the place it stands
 * at; the last place's land, names and water never stand in. What stood in while the view stayed open still does: only a
 * horizon asked for or drawn since the view's last opening may ([drew]). The app brought back with a sky view open, a place
 * chosen and "Back to here" are openings too ([afresh]). No Android here: the unit tests load it.
 */
object SkyOpening {
    /** When the Horizon view was last opened (`elapsedRealtime`, ms). */
    @Volatile var horizonMs = 0L
        private set

    /** When the Panorama or the List was last opened, not one from the other (`elapsedRealtime`, ms). */
    @Volatile var panoramaMs = 0L
        private set

    /** How much older than an opening a fix may be and still say where the phone is then, ms (`FixAhead`'s and the position rule's 10 s). */
    const val FIX_MS = 10_000L

    private var last: SkyView? = null

    /**
     * Sky view [view] came on screen at [nowMs] (main thread). The Panorama and the List draw one place (`PanoramaData`), so
     * going from the one to the other goes on following it.
     */
    fun opened(view: SkyView, nowMs: Long) {
        val goesOn = view != SkyView.HORIZON && last != null && last != SkyView.HORIZON
        last = view
        if (view == SkyView.HORIZON) horizonMs = nowMs else if (!goesOn) panoramaMs = nowMs
    }

    /** The app came back with a sky view open, or the views went to another place ([elsewhere]), at [nowMs]: opened again, whichever shows. */
    fun afresh(nowMs: Long) {
        horizonMs = nowMs
        panoramaMs = nowMs
    }

    /** Whether the views going from the chosen point [from] to [to] (null: the phone's position) stand at another place; a height alone is not one. */
    fun elsewhere(from: HorizonPoint?, to: HorizonPoint?): Boolean = from?.lat != to?.lat || from?.lon != to?.lon

    /**
     * Whether a view opened at [openedMs] that stands at a fix taken at [fixMs] (null: not at a fix, or no time) stands where the
     * phone is. Back in the app the fix is the one from before leaving until the next comes: land drawn there is not drawn since.
     */
    fun fixCounts(fixMs: Long?, openedMs: Long): Boolean = fixMs == null || fixMs >= openedMs - FIX_MS

    /** The sky views closed (main thread). */
    fun closed() {
        last = null
    }

    /** Whether [h] was asked for or drawn since the Horizon view's last opening: it, its names and its water may stand in. */
    fun drew(h: Gnss.HorizonState): Boolean = h.seenMs >= horizonMs
}
