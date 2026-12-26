package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Want
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** T573a: the area list as [LoopRecords] reads and writes it. */
internal interface AreaBook {
    /** What the list is read and changed under. */
    val lock: Any

    /** Every record; null while any part of the list cannot be read. */
    fun records(): List<Areas.Record>?

    /** The count of the list's last save. */
    val count: Long

    /** The record of [id] as [by] makes it, in memory and on the disk; one that [by] leaves as it is is not written. Null: there is none. */
    fun update(id: String, by: (Areas.Record) -> Areas.Record): Areas.Record?

    /** Whether the last change reached the disk. */
    val saved: Boolean

    /** A new area that was refused leaves nothing. */
    fun remove(id: String)
}

/** T573a: what [LoopRecords] needs to know of the app. */
internal interface LoopApp {
    /** The want that the record [r] shows, under the record's id. */
    fun want(r: Areas.Record): Want

    /** Its tiles are still to be moved into blocks. */
    fun pending(id: String): Boolean

    /** The blocks of an unpacked file's area. */
    fun files(id: String): BlockSet?

    val budgetMb: Long
    val pinnedBytes: Long

    /** What a pass over [r] would bring. */
    fun cost(r: Areas.Record): Cost

    /** What of [r] is on the phone. */
    fun held(r: Areas.Record): Held

    /** The size of all of [r]. */
    fun estimate(r: Areas.Record): Long

    /** The source now, as a record names it; null: none. */
    val server: String?
    val public: Boolean

    /** What the source calls its contents now, by its key; and how often that has changed in this process. */
    fun versions(): Map<String, Map<String, String>>
    fun versionChanges(): Long

    /** A pass over [r] begins, before a tile of it changes; [auto]: the automatic refresh's, or one that asks nobody. */
    fun began(r: Areas.Record, auto: Boolean) = Unit

    /** It is over, and [r] is written; null: the area went meanwhile. */
    fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) = Unit

    /** [adds] bytes come and [replaces] go; [elevationOnly]: no map tile is among them. */
    class Cost(val adds: Long, val replaces: Long = 0L, val elevationOnly: Boolean = false)

    class Held(val bytes: Long, val tiles: Int)
}

/**
 * T573a (ADR 0089): the area list as the loop sees it, and what the loop writes into a record.
 *
 * - **A finished area stays "done"** whatever becomes of an update of it: its blocks are all still there. Only a raise of detail that was
 *   started is unfinished.
 * - **The automatic refresh writes nothing** but a whole end: the versions and the size.
 * - **The budget** is asked at the beginning of each pass, for what it adds. A new area that does not fit goes, any other says why, and nobody
 *   tries again until the budget changes or the user taps. An area that may be cleared is kept from the moment it fits.
 * - **A crash** that comes back at the same place is found at the next beginning in a new process: as many tiles are held as at the
 *   last ([AutoResume.runFrom]). After [ResumeCheck.MAX_FAILURES] of them the tap is dropped and the row says so.
 * - **The public host** is asked only for a tap: an unfinished area without one waits for it, and says so ([waitForTaps]).
 */
internal class LoopRecords(
    private val book: AreaBook,
    private val app: LoopApp,
    private val asks: Asks,
    private val now: () -> Long = System::currentTimeMillis,
) : LoopAreas {
    private class Begun(val at: Long, val versionChanges: Long)

    private val under = ConcurrentHashMap<String, Begun>()

    /** The areas a pass of this process began, so that its next is no restart after a crash. */
    private val begun: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override val lock: Any get() = book.lock

    override fun list(): LoopAreas.Listing? {
        val (records, count) = synchronized(lock) { (book.records() ?: return null) to book.count }
        return LoopAreas.Listing(records.map(::area), count, app::files)
    }

    private fun area(r: Areas.Record): LoopArea {
        val kept = when {
            r.pack != null || Areas.peakNames(r) -> null
            r.opaque != null -> AreaAsk.of(opaquePinArea(r.area, AreaDownload.heapTiles()))
            else -> AreaAsk.of(r.area)
        }
        val asked = if (r.opaque != null) null else if (kept != null && r.raise?.deferred == true) AreaAsk.of(r.heldArea) else kept
        return LoopArea(
            app.want(r), kept, asked, done = r.isWhole, pinned = r.pinned, cancelled = r.cancelled, gated = app.pending(r.id), settled = r.inBlocks,
            resumes = goesOn(r, app.budgetMb), refreshes = AutoRefresh.refreshable(r),
        )
    }

    private fun record(id: String): Areas.Record? = synchronized(lock) { book.records()?.firstOrNull { it.id == id } }

    override fun setCancelled(id: String, on: Boolean): Boolean = false

    /** The user taps [id]: what an earlier try left on its record goes. */
    fun tapped(id: String) = Unit

    override fun began(area: LoopArea, tap: Asks.Tap?): Boolean = true

    override fun ended(area: LoopArea, end: Reconciler.Ended) = Unit

    /** On the public host: each unfinished area that no tap asks for waits for one. */
    fun waitForTaps() = Unit

    companion object {
        /** Before the tiles held in [AutoResume.runFrom]; what an older app wrote there is a row of its walk. */
        const val HELD = "held:"
    }
}

/** T573a: whether [this] is finished: all of it was fetched once, at the detail it holds. A started raise is not, nor an area in parts before its last. */
internal val Areas.Record.isWhole: Boolean get() = state == "done" && raise?.deferred != false && parts?.let { it.updating || it.saved >= it.count } != false

/** T573a: the state of a record that nothing runs for. */
private val Areas.Record.cutState: String get() = if (isWhole) state else "partial"

private val Areas.Record.stoppedLine: String get() = if (isWhole) UPDATE_STOPPED else RESUME_STOPPED

/** T573a: whether an unfinished [r] goes on without being asked, on a server; [budgetMb]: the budget now. Pure, tested. */
internal fun goesOn(r: Areas.Record, budgetMb: Long): Boolean =
    r.pack == null && r.opaque == null && !Areas.peakNames(r) && !r.isWhole && !r.cancelled && r.raise?.deferred != true && r.parts?.started != false &&
        r.state in setOf("pending", "downloading", "partial") && r.autoResume.let { it?.stopped == null || it.stopped == AutoResume.STOP_REFUSED && it.budgetMb != budgetMb }

/** T573a: the line of a tap that has spent its 3,000 map tiles, as [capContinueLine] says it of the 50 MB. */
internal fun capTilesLine(action: String): String =
    "$CAP_TILES_PREFIX, the most the public map source allows a download; the tiles fetched so far are kept. $action fetches the rest as a new download."

internal const val CAP_TILES_PREFIX = "Stopped at 3,000 map tiles"

/** T573a: an unfinished area on the public map source that no tap asks for. */
internal const val WAITS_FOR_TAP = "Not finished. The public map source is asked only after a tap: Continue fetches the rest."

/** T573a: [RESUME_STOPPED] for the update of an area that is whole. */
internal const val UPDATE_STOPPED = "The update kept failing, so it stopped trying. Update tries again."
