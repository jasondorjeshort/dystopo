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

    /** [r] in the place of the record of its id, or as a new one, in memory and on the disk. */
    fun put(r: Areas.Record)

    /** Whether the last change reached the disk. */
    val saved: Boolean

    /** [Areas.Record.moved] for [id], on the disk before anybody reads it; false where the disk does not take it. */
    fun markMoved(id: String): Boolean

    /** A new area whose tap could not be stored leaves nothing. */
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
    fun cost(r: Areas.Record, update: Boolean? = null): Cost

    /** What of [r] is on the phone. */
    fun held(r: Areas.Record): Held

    /** The source now, as a record names it; null: none. */
    val server: String?
    val public: Boolean

    /** What the source calls its contents now, by its key; and how often that has changed in this process. */
    fun versions(): Map<String, Map<String, String>>
    fun versionChanges(): Long

    /** A pass over [r] begins, and why, before a tile of it changes. */
    fun began(r: Areas.Record, cause: Reconciler.Cause) = Unit

    /** It is over, and [r] is written; null: the area went meanwhile. */
    fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended, auto: Boolean) = Unit

    /**
     * [adds] bytes come and [replaces] go; [elevationOnly]: no map tile is among them; else [mapTiles] of the [tiles] that come are, of about [mapBytes].
     * [ofMaps]: the tiles that do not come only because a mounted map has their ground. T619: [renews] of the [tiles] take the place of older ones on the phone.
     */
    class Cost(val adds: Long, val replaces: Long = 0L, val elevationOnly: Boolean = false, val mapTiles: Long = 0L, val tiles: Long = 0L, val ofMaps: Long = 0L, val mapBytes: Long = 0L, val renews: Long = 0L)

    /** [done]: the tiles that need nothing more; of a finished area whose Update runs, [tiles] stay and these grow. T619: [left] more bytes make it whole ([AreaStanding.bytesLeft]). */
    class Held(val bytes: Long, val tiles: Int, val done: Int, val left: Long = 0L) {
        /** The size of all of it. */
        val planned: Long get() = bytes + left
    }
}

/**
 * T573a (ADR 0089): the area list as the loop sees it, and what the loop writes into a record.
 *
 * - **A finished area stays "done"** whatever becomes of an update of it: its blocks are all still there. Only a raise of detail that was
 *   started is unfinished.
 * - **The automatic refresh writes nothing** but a whole end: the versions and the size.
 * - **Nothing begins before the disk has the mark** that the area's older tiles may go into blocks ([movedAtDownload], T572b).
 * - **The budget** is asked at the beginning of each pass, for what it adds. An area that does not fit says why, a new one too, and nobody
 *   tries again until the budget changes or the user taps. An area that may be cleared is kept from the moment it fits. T619: what a pass adds
 *   is reckoned from the tiles the area has, and the ground beyond may be steeper: so a pass that uses the budget up ends, and says the same ([overBudget]).
 * - **A crash** that comes back at the same place is found at the next beginning in a new process: as many tiles need nothing more as at
 *   the last ([AutoResume.runFrom]; a renewed tile counts, though as many are held as before), and no end was seen. After
 *   [ResumeCheck.MAX_FAILURES] of them the tap is dropped and the row says so.
 * - **The public host** is asked only for a tap: an unfinished area without one waits for it, and says so ([waitForTaps]).
 */
internal class LoopRecords(
    private val book: AreaBook,
    private val app: LoopApp,
    private val asks: Asks,
    private val now: () -> Long = System::currentTimeMillis,
) : LoopAreas {
    /** [grows]: it only adds; an update holds the old and the new for a while, past the budget too (T413). */
    private class Begun(val at: Long, val versionChanges: Long, val auto: Boolean, val grows: Boolean) {
        /** When the budget was looked at last. */
        @Volatile var checked = at

        /** When the size was written last, and how long it took to count. */
        @Volatile var sized = at
        @Volatile var took = 0L
    }

    private val under = ConcurrentHashMap<String, Begun>()

    /** The areas a pass of this process began, so that its next is no restart after a crash. */
    private val begun: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override val lock: Any get() = book.lock

    override fun list(): LoopAreas.Listing? {
        val (records, count) = synchronized(lock) { (book.records() ?: return null) to book.count }
        return LoopAreas.Listing(records.map(::area), count, app::files)
    }

    private fun area(r: Areas.Record): LoopArea {
        val kept = keptAsk(r)
        val asked = if (r.opaque != null) null else if (kept != null && r.raise?.deferred == true) AreaAsk.of(r.heldArea) else kept
        return LoopArea(
            app.want(r), kept, asked, done = r.isWhole, pinned = r.pinned, cancelled = r.cancelled, gated = app.pending(r.id), settled = r.inBlocks,
            resumes = goesOn(r, app.budgetMb), refreshes = AutoRefresh.refreshable(r),
        )
    }

    private fun record(id: String): Areas.Record? = synchronized(lock) { book.records()?.firstOrNull { it.id == id } }

    /** A raise that is cancelled is a raise left for later, and the area is finished at the detail it holds. */
    override fun setCancelled(id: String, on: Boolean): Boolean = synchronized(lock) {
        val before = record(id) ?: return false
        book.update(id) { r ->
            when {
                on && r.raise?.deferred == false -> r.copy(state = "done", raise = r.raise.copy(deferred = true), error = null, autoResume = null)
                on -> r.copy(cancelled = true, state = if (r.isWhole) r.state else "cancelled")
                else -> r.copy(cancelled = false, state = if (r.state == "cancelled") "partial" else r.state)
            }
        }
        if (!book.saved) {
            book.update(id) { before }
            throw IOException("the area list could not be saved")
        }
        before.cancelled
    }

    override fun began(area: LoopArea, tap: Asks.Tap?, cause: Reconciler.Cause): Boolean {
        val r = record(area.id) ?: return false
        val auto = area.done && tap == null
        val cost = app.cost(r, tap?.update ?: area.done) // T625: without a tap a finished area is refreshed, an unfinished one only gets what it lacks
        val why = refusal(r, cost)
        if (why != null) {
            if (auto) return false
            if (r.raise?.deferred == false) book.update(r.id) { it.copy(state = "done", raise = r.raise.copy(deferred = true), error = why, autoResume = null) } // left for later, as a cancelled one is
            else book.update(r.id) { it.copy(state = it.cutState, error = why, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_REFUSED, budgetMb = app.budgetMb, runFrom = null)) }
            return false
        }
        try {
            movedAtDownload(r.takeUnless(AreaDownload::neverStarted)) { book.markMoved(r.id) }
        } catch (e: IllegalStateException) {
            if (!auto) book.update(r.id) { it.copy(state = it.cutState, error = e.message) }
            throw e // the run ends, the tap stays, and the back-off tries again
        }
        if (!auto) {
            val from = DONE + app.held(r).done
            val before = r.autoResume ?: AutoResume()
            val failures = if (!begun.add(r.id) || before.runFrom == null) before.failures else if (before.runFrom == from) before.failures + 1 else 0
            if (failures >= ResumeCheck.MAX_FAILURES) {
                book.update(r.id) { it.copy(state = it.cutState, error = it.stoppedLine, autoResume = before.copy(failures = failures, stopped = AutoResume.STOP_FAILURES, runFrom = null, nextAt = 0L)) }
                return false
            }
            book.update(r.id) {
                it.copy(
                    state = if (it.isWhole) it.state else "downloading", error = null, pinned = true, source = app.server ?: it.source,
                    versions = it.versions.ifEmpty { app.versions() }, autoResume = before.copy(failures = failures, stopped = null, runFrom = from, nextAt = 0L, foregroundRefusedAt = null),
                )
            }
        }
        under[r.id] = Begun(now(), app.versionChanges(), auto, grows = !auto && (!r.isWhole || cost.replaces == 0L))
        app.began(r, cause)
        return true
    }

    /** Why the budget does not let a pass over [r] begin; null: it fits. */
    fun refusal(r: Areas.Record, cost: LoopApp.Cost = app.cost(r)): String? {
        val own = if (r.pinned) r.bytes else 0L
        val after = r.bytes + (cost.adds - cost.replaces).coerceAtLeast(0L)
        return when {
            after <= own -> null
            r.isWhole && cost.elevationOnly && r.pinned -> elevationBudgetLine(r.area, app.pinnedBytes, cost.adds, cost.replaces, app.budgetMb)
            else -> budgetRefusal(r.area, app.pinnedBytes, after, own, app.budgetMb)
        }
    }

    /**
     * T619: whether the pass over [id] has used the offline budget up though it was to fit: the ground it came to has larger tiles than the area had. The bytes on
     * the phone say so, no estimate; asked at every tile, it looks once in [CHECK_MS]. What goes past the budget is what comes in that time, and on top of it the blocks
     * under way: their tiles are in memory and not counted yet, and those that came are still saved. A pass that this leaves whole is finished ([Reconciler.Ended.finished]).
     */
    fun overBudget(id: String): Boolean {
        val b = under[id]?.takeIf { it.grows } ?: return false
        val at = now()
        if (at - b.checked in 0 until CHECK_MS) return false
        b.checked = at
        return app.pinnedBytes > app.budgetMb * MB
    }

    /** What [r] says once [overBudget] ended its pass: the budget's own sentence, with the size as it is known by now. */
    private fun budgetLine(r: Areas.Record, held: LoopApp.Held): String? {
        val pinned = app.pinnedBytes
        val left = maxOf(held.left, app.budgetMb * MB - pinned + 1) // what came last may have gone again
        return budgetRefusal(r.area, pinned, held.bytes + left, held.bytes, app.budgetMb)
    }

    private val sizing = java.util.concurrent.locks.ReentrantLock()

    /** While a pass over [id] is under way: its record's size, for its row, every [SIZE_MS] at most and in a twentieth of the time. An automatic refresh writes nothing. */
    fun size(id: String) {
        val b = under[id]?.takeIf { !it.auto } ?: return
        if (!sizing.tryLock()) return
        try {
            val at = now()
            if (at - b.sized in 0 until maxOf(SIZE_MS, REST * b.took)) return
            val held = app.held(record(id) ?: return)
            b.sized = now()
            b.took = (b.sized - at).coerceAtLeast(0L)
            if (under[id] === b) book.update(id) { it.copy(bytes = held.bytes, tiles = held.tiles, estimateBytes = held.planned) }
        } finally {
            sizing.unlock()
        }
    }

    /** The record is written, then the app is told. T583a: it is told too where that throws, of a pass that left something, with the record as it stands. */
    override fun ended(area: LoopArea, end: Reconciler.Ended) {
        val auto = area.done && end.tap == null
        val r = try {
            write(area, end, auto)
        } catch (e: Throwable) {
            val fault = Reconciler.Ended(Reconciler.Reason.FAULT, end.tap, null, end.heldBack, end.fetched, end.failed, end.replaced, end.looseLeft, e.message ?: e.javaClass.simpleName, end.silent)
            try { app.ended(area.id, runCatching { record(area.id) }.getOrNull(), fault, auto) } catch (also: Exception) { e.addSuppressed(also) }
            throw e
        }
        try {
            // T573b: a spent tap that came with another's stays: the next tap on that area gives it a grant again.
            if (end.tap != null && r != null && (end.reason == Reconciler.Reason.BUDGET || end.reason == Reconciler.Reason.GRANT && end.tap.with == null || !r.cancelled && r.autoResume?.stopped == AutoResume.STOP_FAILURES)) asks.drop(area.id, end.tap, unfinished = !r.isWhole)
        } finally {
            app.ended(area.id, r, end, auto)
        }
    }

    /** The record of [area] after its pass. */
    private fun write(area: LoopArea, end: Reconciler.Ended, auto: Boolean): Areas.Record? {
        val b = under.remove(area.id)
        val moved = b == null || b.versionChanges != app.versionChanges()
        val ms = if (b == null || auto) 0L else (now() - b.at).coerceAtLeast(0L)
        val whole = end.finished
        val lost = end.reason == Reconciler.Reason.GONE || end.reason == Reconciler.Reason.UNREADABLE
        // Counting a large area takes a while, and is done before anybody has to wait for the list.
        val size = if (lost || auto && !whole) null else record(area.id)?.let(app::held)
        return if (lost) book.update(area.id, ::seen) else book.update(area.id) { r ->
            val n = if (end.looked && !r.inBlocks) r.copy(byBlocks = true) else r
            if (size == null) n else if (whole) whole(n, size, moved, ms) else cut(n, size, end, ms)
        }
    }

    /** [r] after a pass of which nothing is to be written but that it ended, and was no crash. */
    private fun seen(r: Areas.Record): Areas.Record = r.autoResume?.takeIf { it.runFrom?.startsWith(DONE) == true }?.let { r.copy(autoResume = it.copy(runFrom = null)) } ?: r

    /** [r] after a pass that left nothing to fetch. While a raise waits this says it of the detail held. */
    private fun whole(r: Areas.Record, size: LoopApp.Held, moved: Boolean, ms: Long): Areas.Record = r.copy(
        state = "done", error = null, cursor = null, autoResume = null, heldInPart = false, raise = r.raise?.takeIf { it.deferred },
        bytes = size.bytes, tiles = size.tiles, estimateBytes = size.planned, versions = if (moved) r.versions else app.versions(), downloadMs = if (ms == 0L) r.downloadMs else (r.downloadMs ?: 0L) + ms,
    )

    /** [r] after a pass that a tap or an unfinished area began, and that left something. */
    private fun cut(r: Areas.Record, size: LoopApp.Held, end: Reconciler.Ended, ms: Long): Areas.Record {
        val n = r.copy(state = if (r.cancelled && !r.isWhole) "cancelled" else r.cutState, bytes = size.bytes, tiles = size.tiles, estimateBytes = size.planned, downloadMs = (r.downloadMs ?: 0L) + ms)
        val action = if (r.isWhole) OfflineMapList.UPDATE else if (r.raise != null) OfflineMapList.START else OfflineMapList.CONTINUE
        if (end.reason == Reconciler.Reason.CANCELLED || r.cancelled) return n.copy(error = null, autoResume = null)
        if (end.reason == Reconciler.Reason.GRANT) {
            return n.copy(error = if (asks.outOfTiles(r.id, Reconciler.HOST)) capTilesLine(action) else capContinueLine(action), autoResume = (r.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, runFrom = null, nextAt = 0L))
        }
        if (end.reason == Reconciler.Reason.BUDGET) { // T619: as [began] refuses one
            val line = budgetLine(r, size)
            return if (r.raise?.deferred == false) n.copy(state = "done", raise = r.raise.copy(deferred = true), error = line, autoResume = null)
            else n.copy(error = line, autoResume = (r.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_REFUSED, budgetMb = app.budgetMb, runFrom = null, nextAt = 0L))
        }
        val outside = end.reason == Reconciler.Reason.NETWORK || end.reason == Reconciler.Reason.FULL || end.reason == Reconciler.Reason.PAUSED || end.reason == Reconciler.Reason.DAY
        val after = afterRun(r.autoResume, "partial", progressed = end.fetched > 0, stalled = outside, now = now(), budgetMb = app.budgetMb)!!
        val heldBack = end.reason == Reconciler.Reason.DONE && end.left == 0 // and it is not whole: what is left failed three times
        val line = when (end.reason) {
            Reconciler.Reason.PAUSED -> RESUME_PAUSED
            Reconciler.Reason.NETWORK, Reconciler.Reason.FULL -> stalledLine(full = end.reason == Reconciler.Reason.FULL)
            Reconciler.Reason.DISK, Reconciler.Reason.FAULT -> end.why
            else -> if (end.failed > 0) failedTilesLine(end.failed) else if (heldBack) r.stoppedLine else null
        }
        return n.copy(
            error = if (after.stopped != null && !heldBack) r.stoppedLine else line,
            autoResume = if (heldBack) after.copy(stopped = AutoResume.STOP_FAILURES, nextAt = 0L) else after,
        )
    }

    /**
     * On the public host: each unfinished area that would go on by itself, and that no tap with a grant left asks for, waits for one. An older app waits too. Added
     * detail is left for later instead. T573b: the row of one that waits already says how many taps are left, which its blocks know.
     */
    fun waitForTaps() {
        if (!app.public) return
        for (r in synchronized(lock) { book.records() }.orEmpty()) {
            if (r.pack != null || r.opaque != null || asks.left(r.id, Reconciler.HOST)) continue
            if (goesOn(r, app.budgetMb)) book.update(r.id) {
                if (it.raise != null) it.copy(state = "done", raise = it.raise.copy(deferred = true), error = null, autoResume = null)
                else it.copy(state = it.cutState, error = WAITS_FOR_TAP, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = AutoResume.STOP_CAP, runFrom = null, nextAt = 0L), byBlocks = true)
            } else if (OfflineMapList.capWaits(r) && (r.error == null || !r.inBlocks)) book.update(r.id) { it.copy(error = it.error ?: WAITS_FOR_TAP, byBlocks = true) }
        }
    }

    companion object {
        /** Before the tiles that need nothing more in [AutoResume.runFrom]; what an older app wrote there is a row of its walk. */
        const val DONE = "done:"
        const val SIZE_MS = 2_000L
        const val CHECK_MS = 1_000L
        private const val MB = 1024L * 1024L
        private const val REST = 20L
    }
}

/** T573a: whether [this] is finished: all of it was fetched once, at the detail it holds. A started raise is not. */
internal val Areas.Record.isWhole: Boolean get() = state == "done" && raise?.deferred != false

/** T573a: nothing of [this] was ever asked for, though the budget may have refused it at its turn: its next run is a new download, not an update. */
internal val Areas.Record.isNew: Boolean get() = AreaDownload.neverStarted(if (state == "partial") copy(state = "pending") else this)

/** T573a: a record that is asked for: what an earlier try left on it goes. */
internal fun Areas.Record.tapped(): Areas.Record = copy(error = null, autoResume = null)

/** T573a: the state of a record that nothing runs for. */
private val Areas.Record.cutState: String get() = if (isWhole) state else "partial"

private val Areas.Record.stoppedLine: String get() = if (isWhole) UPDATE_STOPPED else RESUME_STOPPED

/** T573a: whether an unfinished [r] goes on without being asked, on a server; [budgetMb]: the budget now. Pure, tested. */
internal fun goesOn(r: Areas.Record, budgetMb: Long): Boolean =
    r.pack == null && r.opaque == null && !Areas.peakNames(r) && !r.isWhole && !r.cancelled && r.raise?.deferred != true &&
        r.state in setOf("pending", "downloading", "partial") && r.autoResume.let { it?.stopped == null || it.stopped == AutoResume.STOP_REFUSED && it.budgetMb != budgetMb }

/** T573a: the line of a tap that has spent its 3,000 map tiles, as [capContinueLine] says it of the 50 MB. */
internal fun capTilesLine(action: String): String =
    "$CAP_TILES_PREFIX, the most the public map source allows a download; the tiles fetched so far are kept. $action fetches the rest as a new download."

internal const val CAP_TILES_PREFIX = "Stopped at 3,000 map tiles"

/** T573a: an unfinished area on the public map source that no tap asks for. */
internal const val WAITS_FOR_TAP = "Not finished. The public map source is asked only after a tap: Continue fetches the rest."

/** T573a: [RESUME_STOPPED] for the update of an area that is whole. */
internal const val UPDATE_STOPPED = "The update kept failing, so it stopped trying. Update tries again."

/** T573a: what [r] keeps in the blocks; null: nothing (a mounted map's row, peak names). Of an area this app cannot read, its box. */
internal fun keptAsk(r: Areas.Record): AreaAsk? = when {
    r.pack != null || Areas.peakNames(r) -> null
    r.opaque != null -> AreaAsk.of(opaquePinArea(r.area, AreaDownload.heapTiles()))
    else -> AreaAsk.of(r.area)
}
