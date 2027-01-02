package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.asTile
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockNeed
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRefreshInput
import io.github.jasondorjeshort.dystopo.areas.BlockRefreshPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockWant
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.RefreshMode
import io.github.jasondorjeshort.dystopo.areas.RefreshTrigger
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.TileSizes
import io.github.jasondorjeshort.dystopo.areas.Want
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/**
 * T573a: one area as the loop sees it. [kept] is what it wants to its target, [asked] what may be asked for now: the depth it holds while
 * added detail waits for "Later". Either is null for an area that wants nothing of the blocks (a mounted map's row, peak names).
 */
internal class LoopArea(
    val want: Want,
    val kept: AreaAsk?,
    val asked: AreaAsk? = kept,
    val done: Boolean = false,
    /** False: "May be cleared". Kept as it is, and asked for only by a tap, which pins it. */
    val pinned: Boolean = true,
    val cancelled: Boolean = false,
    /** Its tiles are being moved into blocks in this process, or are sure to be: nothing is asked for it until that is over (T572b). */
    val gated: Boolean = false,
    /**
     * Its blocks say how it stands: all of it lies in them, or a pass of this loop looked at every one ([Reconciler.Ended.looked]). Before that its
     * record speaks: what a finished area lacks after an upgrade may have come from a mounted map, and nobody has missed it.
     */
    val settled: Boolean = true,
    /** Unfinished, and goes on by itself. */
    val resumes: Boolean = false,
    /** The automatic refresh may take it. */
    val refreshes: Boolean = true,
) {
    val id: String get() = want.id

    /** Whether anything may be asked for it now; for the user's tap that is enough. */
    val askable: Boolean get() = asked != null && !gated

    /** Whether the loop may ask for it by itself. */
    val open: Boolean get() = askable && (done || !cancelled)
}

/** T573a: the area list, as the loop needs it. */
internal interface LoopAreas {
    /** What the list is read and changed under. */
    val lock: Any

    /** Every area; null while any part of the list cannot be read. */
    fun list(): Listing?

    /**
     * Writes into the record of [id] whether it is cancelled ([on]); what it said before. Only the loop calls it, for [Reconciler.cancel] and for a
     * tap, which takes the cancel back. Without such a record: false. Thrown out of it: nothing has changed.
     */
    @Throws(IOException::class)
    fun setCancelled(id: String, on: Boolean): Boolean

    /**
     * A pass over [area] is about to begin, for [tap] or by itself, and why: its record says so, one that may be cleared is pinned. It does not
     * touch the record's cancel, which may have come since [area] was read. False: refused (the budget), and its row says why.
     */
    fun began(area: LoopArea, tap: Asks.Tap?, cause: Reconciler.Cause = Reconciler.Cause.of(area, tap)): Boolean

    /** The pass is over. A record is written only where it differs. */
    fun ended(area: LoopArea, end: Reconciler.Ended)

    /** [count]: of the list's last save, as a release names it ([ReleaseLog]). [files]: the blocks of an unpacked file's area. */
    class Listing(val areas: List<LoopArea>, val count: Long, val files: (areaId: String) -> BlockSet? = { null })
}

/** T573a: who the loop asks: the server, or the public host ([public]). */
internal interface LoopSource {
    val public: Boolean

    /** T586: it is a phone nearby, on a phone that has no other source: it gives what is missing and renews nothing ([SourceOffer.nearby]). */
    val nearby: Boolean get() = false

    /** The copy it gives now of a layer: `<source>/<route>[@<version>]`. */
    fun copyOf(layer: BlockLayer): String

    /** Whether its versions are known. Asks the network now where that is due. */
    fun ready(): Boolean
    fun get(t: BlockGather.Tile): Fetch

    /** Whether a loose tile of the phone is good enough for a saved block. */
    fun takes(t: BlockGather.Tile, tile: BlockTile): Boolean = true
    val elevationDeepest: Int get() = BlockLayer.ELEVATION.deepest

    /** Phones nearby, asked first for what is missing. They cost no grant. */
    val peers: List<BlockGather.From> get() = emptyList()

    /** T583b: what it says of the blocks [keys] by content, each to [depth], [BlockListing.MOST] at most; null: nothing that can be used, as an older server. [pause] waits so many ms and says whether to go on. */
    fun listing(layer: BlockLayer, depth: Int, keys: List<BlockKey>, pause: (Long) -> Boolean): BlockListing? = null

    /** T583b: the same of the tiles of one block. */
    fun listing(key: BlockKey, depth: Int, pause: (Long) -> Boolean): TileListing? = null

    /** Around the gathering of each block. */
    fun <T> during(gather: () -> T): T = gather()
}

/** T573a: the day's limit on what the app fetches by itself. */
internal interface LoopDay {
    fun allowance(): RefreshAllowance
    fun reached(): Boolean
    fun count(bytes: Long)
}

/**
 * T573a (ADR 0089): one loop compares what the areas want with the blocks held, and fetches, refreshes or deletes the difference.
 *
 * **State.** The area list, the block files, the taps ([Asks]), the releases ([ReleaseLog]) and the ledger by block ([BlockLedger]) are
 * all there is, and all on the disk. Nothing in memory is needed after a kill: a block is fetched because it is missing, not because a
 * list of jobs says so.
 *
 * **What causes a request:** a stored tap; on a server also an unfinished area that goes on by itself, and the automatic refresh. On the
 * public host never the state alone. **What deletes:** a recorded release, and a commit that takes an older copy's place (or, after a kill
 * between the two, the next pass, once the new copy is known to have all); a list
 * that cannot be read stops both and every fetch.
 *
 * **What causes a run:** [wake] alone; the loop never wakes itself. After a run that ended in [Reason.NETWORK] (48 tiles in a row that did not
 * come, or a pass whose last word was a failure and no answer after it) the only wake that asks by itself is the back-off's ([Pace]): whatever else
 * wakes the loop meanwhile asks nobody. Such an end takes no tap away, and holds back only what the source itself refused
 * ([Fetch.Unavailable.reached]); the area and the blocks that failed come last in the next run, so that what a source never gives does not
 * keep the rest from coming. A source that refused all it was asked for an area, [STALL_TILES] tiles or more of both layers together, three runs in a row, holds back
 * all that is still due of it there: the number of requests to a host that says no does not grow with the area.
 *
 * **A short outage** (T628): a tile nobody was asked for, as the source is marked down for some seconds ([Fetch.Unavailable.asked]), did not fail: the pass
 * waits the mark out and asks for it again. Only [MOST_AWAY_MS] in a row without an answer end the pass in [Reason.NETWORK].
 *
 * **What a tap renews** (T625): tiles whose source names a newer version, always. Those that are only old by age ([BlockNeed.byAge]), and of which nobody knows whether the
 * source has others, only where the tap was an Update's or the area lacked nothing at it ([Asks.Tap.update]): a Save in Edit shape and its Continue bring the new
 * ground alone, and a new area takes the old tiles of its ground as they are.
 *
 * **A cancel** is in the area's record and stays, over a new day, the app's next opening and a restart, until the user taps the area
 * (Download, Update, Continue, Retry, a change of detail that is started) or it gets another record (another shape or detail).
 *
 * **The overview above the trunk** (the map at z0 to z7, the elevation at z0 to z5) no area wants and nobody asks for; but older apps kept such tiles, and
 * T572b's move put them into the store, where they are read first. One that is held stays, and a tap or the automatic
 * refresh renews it with the area once it is stale. Nothing else counts it: it is never missing, in no row, and one the source refuses holds nothing back.
 *
 * [run] takes one area at a time ([Pass]) until none is left that may be asked for; an area is passed once a run, so what fails is
 * tried again at the next wake and not at once. Within a pass a version never chases another: what was fetched since its cause (the tap,
 * the app's opening) is not fetched again, whatever the source announces meanwhile. An unfinished area that goes on by itself asks for what is
 * missing or known to be worse, never for what is only older: that is the automatic refresh's, inside the day's limit, or a tap's.
 *
 * **What a refresh fetches** (T583b): a versioned server is asked by the block what its tiles are ([LoopSource.listing]) before a block is
 * renewed, and only the tiles that differ, or that the server does not hold, are fetched ([Refresh] has the rules); the rest is taken from the block held, and the whole
 * is written as one block of the new version. Whatever is no good answer makes the pass go on as with a server that has no listing; it is no failure of any block.
 *
 * One run at a time; [wake] sees to it. [parallel] blocks are gathered at once, their tiles on [pool]; with 1 and no pool everything runs on
 * the caller's thread, in the same order each time (the tests').
 */
internal class Reconciler(
    private val store: BlockStore,
    private val held: BothStores,
    private val areas: LoopAreas,
    private val releases: ReleaseLog<*>,
    private val asks: Asks,
    private val ledger: BlockLedger,
    /** The source now; null: none. */
    private val source: () -> LoopSource?,
    /** Deletes loose tiles by their keys. */
    private val dropLoose: (List<String>) -> Unit,
    private val day: LoopDay,
    /** The parts of mounted maps in a block, where the map covers the wanted ground. */
    private val maps: (BlockKey) -> List<BlockCopy> = { emptyList() },
    /** Whether the user gave a copy up ("Update from ..."). */
    private val givenUp: (BlockCopy) -> Boolean = { false },
    /** The z11 square under the middle of the map: near it first. */
    private val view: () -> Pair<Int, Int>? = { null },
    /** The areas under the middle of the map. */
    private val focus: () -> Set<String> = { emptySet() },
    private val trips: () -> Map<String, Long> = { emptyMap() },
    private val versionSeenMs: () -> Map<BlockLayer, Long> = { emptyMap() },
    /** When a loose tile was fetched; null when nothing says. */
    private val dateOf: (BlockGather.Tile) -> Long? = { null },
    private val before: (BlockKey) -> Unit = {},
    private val room: () -> Long = { Long.MAX_VALUE },
    private val now: () -> Long = System::currentTimeMillis,
    private val builtMs: Long = BlockClock.WRITTEN_MS,
    private val parallel: Int = BlockGather.MAX_OPEN,
    private val pool: ExecutorService? = null,
    /** Spaces the runs that ask; null: the owner does. */
    private val pace: Pace? = null,
    /** Waits so many ms, before the server is asked again for what it was still working out. */
    private val wait: (Long) -> Unit = Thread::sleep,
    /** Hears, for the log, why a roads row that an area's tap brought goes on or waits; when that changes. */
    private val told: (String) -> Unit = {},
    /** Hands a run to the loop's thread. */
    execute: (Runnable) -> Unit,
) {
    /** Why a pass ended. */
    enum class Reason {
        /** Everything that could be was looked at. */
        DONE,

        /** The tap's grant from the public host is spent. */
        GRANT,

        /** The day's limit on what the app fetches by itself. */
        DAY, CANCELLED, PAUSED, NETWORK,

        /** Too many tiles failed. */
        FAILING, FULL, DISK,

        /** T619: more came than was reckoned, and the offline budget is used up ([overBudget]). */
        BUDGET,

        /** Something threw that is no fault of the disk ([Ended.why]). */
        FAULT,

        /** The area list cannot be read. */
        UNREADABLE,

        /** The area is not on the list any more, or may not be asked for. */
        GONE,
    }

    /**
     * A pass's end. [left] blocks are still needed, [heldBack] more failed three times; null: not known. [edges] more lack only tiles that the
     * area does not reach with its own shape ([OwnGround]), and did not fail three times. [fetched] tiles came over the
     * network, [failed] tiles did not; [replaced] blocks took an older one's place. [silent]: the pass was to ask nobody.
     */
    class Ended(
        val reason: Reason, val tap: Asks.Tap?, val left: Int?, val heldBack: Int, val fetched: Int, val failed: Int, val replaced: Int, val looseLeft: Boolean, val why: String?,
        val silent: Boolean = false, val edges: Int = 0,
    ) {
        /** Nothing is needed any more of what the area reaches itself. */
        val whole: Boolean get() = left == 0 && heldBack == 0

        /** T619: all of it came: also where the budget ended the pass at the last blocks under way, which were still saved. */
        val finished: Boolean get() = whole && (reason == Reason.DONE || reason == Reason.BUDGET)

        /** Every block was looked at: what is missing now was asked for and did not come. */
        val looked: Boolean get() = reason == Reason.DONE && left != null && (!silent || left == 0)
    }

    // ---- What the areas want ----

    /** Whether [a] may be asked for: by itself, or because the user [tapped] it, whatever its record says of an older cancel. */
    private fun mayAsk(a: LoopArea, tapped: Boolean) = a.open || tapped && a.askable

    /** The two sets of [BlockPlan], made from one state of the list; [asking]: the areas that count; [same]: one that differs in nothing they are made from. */
    private class Sets(val listing: LoopAreas.Listing, val top: Int, val asking: Set<String>, same: Sets? = null) {
        val areas = listing.areas.associateBy { it.id }

        /** Both with the overview above, where it is held ([above]). */
        val wanted: BlockSet = same?.wanted ?: Blocks.wanted(listing.areas.mapNotNull { it.kept }, 0, 0)
        val asked: BlockSet = same?.asked ?: Blocks.wanted(listing.areas.filter { it.id in asking }.map { it.asked!! }, 0, 0)
        private val over: ConcurrentHashMap<String, List<BlockKey>> = same?.over ?: ConcurrentHashMap()
        private val own: ConcurrentHashMap<String, BlockSet> = same?.own ?: ConcurrentHashMap()

        /** What area [id] may ask for by itself; while added detail waits, only what of the depth it holds is kept: what is not kept is not missing. */
        fun ownAsked(id: String): BlockSet = own.getOrPut(id) {
            val a = areas[id]
            Blocks.wanted(listOfNotNull(a?.asked), top).let { if (a == null || a.asked == a.kept) it else it.intersect(wanted) }
        }

        /** Whether [key] lies above all that area [id] asks for of its layer. A roads row asks for z7 itself. */
        fun isAbove(id: String, key: BlockKey) = key.z < (if (key.layer == BlockLayer.MAP) Blocks.TRUNK_TOP else top) && ownAsked(id).depth(key) == null

        /** The overview above area [id], held or not. */
        fun above(id: String): List<BlockKey> = over.getOrPut(id) { Blocks.wanted(listOfNotNull(areas[id]?.asked), 0, 0).walk().map { it.first }.filter { isAbove(id, it) }.toList() }

        /** What area [id] keeps; null when it is not on the list, nor (T585) a file's area that may come back to it. */
        fun ownKept(id: String): BlockSet? = listing.files(id) ?: areas[id]?.let { a -> Blocks.wanted(listOfNotNull(a.kept), Blocks.ELEVATION_TOP) }
    }

    private var made: Pair<List<Any?>, Sets>? = null

    /** The sets of the list as it is now; null while it cannot be read. Made anew only when something they are made from differs. */
    private fun sets(): Sets? = synchronized(areas.lock) { areas.list() }?.let { l ->
        val top = if (source()?.public == false) Blocks.ELEVATION_TOP else Blocks.TRUNK_TOP
        val tapped = asks.all.filter { it.by == Asks.By.USER }.mapTo(HashSet()) { it.area }
        val asking = l.areas.filter { it.pinned && mayAsk(it, it.id in tapped) }.mapTo(HashSet()) { it.id }
        val from = listOf(top) + l.areas.map { listOf(it.id, it.kept, it.asked, it.id in asking) }
        synchronized(this) { Sets(l, top, asking, made?.takeIf { it.first == from }?.second).also { made = from to it } }
    }

    private fun copies(key: BlockKey): List<BlockCopy> = store.copies(key).map { it.copy } + maps(key)

    private fun plan(s: Sets?, offer: (BlockKey) -> SourceOffer?, since: Long? = null) = BlockPlan(
        s?.wanted, s?.listing?.count ?: 0L, now(), ::copies, offer, worse = { k -> offer(k)?.let { ledger.worse(k, it.dataset) } },
        ownWanted = { s?.ownKept(it) }, asked = s?.asked, builtMs = builtMs, sinceMs = since, givenUp = givenUp,
    )

    private fun offersOf(src: LoopSource): Map<BlockLayer, SourceOffer> = BlockLayer.entries.associateWith { l ->
        BlockGather.metaOf(src.copyOf(l)).let { SourceOffer(it.dataset, it.version, if (src.public && l == BlockLayer.MAP) BlockPick.RANK_PUBLIC else null, nearby = src.nearby) }
    }

    /** The overview above area [id] that an older app kept, and that is to be renewed. */
    private fun olderAbove(s: Sets, id: String, plan: BlockPlan): List<BlockNeed> =
        s.above(id).filter { k -> store.files(k).any { !it.staged } }.mapNotNull(plan::need).filter { it.state != BlockState.MET && it.state != BlockState.MISSING }

    private fun isHeldBack(key: BlockKey, offer: SourceOffer?) = offer != null && ledger.isHeldBack(key, offer.dataset, offer.version)

    /** T583b: whether the source was asked for the older block [key] at its version now, and had nothing newer. */
    private fun isKept(key: BlockKey, offer: SourceOffer?) = offer != null && ledger.isKept(key, offer.dataset, offer.version)

    /** The tiles of [key] down to [depth] that the phone does not have of [copy], in a block, kept aside or loose. */
    private fun lacking(copy: String, key: BlockKey, depth: Int): List<Triple<Int, Int, Int>> {
        val tiles = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(key, depth) { z, x, y -> tiles += Triple(z, x, y) }
        val has = held.hasEach(copy, tiles, key.layer.ext)
        return tiles.filterIndexed { i, _ -> !has[i] }
    }

    // ---- From outside ----

    private val coalescer = Coalescer(execute) { run() }

    /** Who wakes the loop. After a stop by the system ([pause]) only the first two begin it again; what else wakes it waits for one of them. */
    enum class Waker {
        /** The user did something that asks for it: a tap. A cancel asks for nothing, nor does a Remove: what its caller left goes while the loop is stopped too. */
        USER,

        /** The system started the job that the loop runs in, or the user opened the app. */
        JOB,

        /** The list, the source, the network, the time, the loop's owner after a failure. */
        OTHER,
    }

    /** Something changed. Joined with a wake that has not begun. */
    fun wake(why: String, by: Waker = Waker.OTHER) {
        synchronized(pauses) {
            if (by == Waker.USER) byUser = false
            if (by == Waker.USER || by == Waker.JOB && !byUser) lifted = true
        }
        if (by != Waker.OTHER) pace?.lift(by == Waker.USER)
        coalescer.request(why)
    }

    /**
     * The user asks for area [id], or the app does ([by]). A user's tap takes an earlier cancel back, in the record too and before it is stored:
     * a kill between the two leaves an area that is not cancelled, and a later cancel is never undone. False: it could not be stored, and nothing
     * happens. [with]: it comes with the tap on that area and spends its grant ([Asks.tap]). What a cancel or a Remove of an area ended of the
     * rows its tap had brought, the next tap on it takes back, and so does another area's that brings the row. T625: [update]: whether it renews what is only old by
     * age; null: as an Update that is not done yet, or where the area lacks nothing now.
     */
    fun tap(id: String, by: Asks.By = Asks.By.USER, with: String? = null, update: Boolean? = null): Boolean {
        val back = (if (by == Asks.By.USER) listOf(id) + asks.endedBy(id) else if (with != null && asks.hasEnded(id)) listOf(id) else emptyList())
        val was = ArrayList<String>()
        try {
            for (x in back) if (areas.setCancelled(x, false)) was += x
            asks.tap(id, by, with, update ?: (asks.isUpdating(id) || lacksNothing(id)))
        } catch (e: IOException) {
            for (x in was) runCatching { areas.setCancelled(x, true) }
            return false
        }
        cancels -= back.toSet()
        sets()?.ownAsked(id)?.let { own -> ledger.clear(id) { own.depth(it) != null } }
        wake("tap", if (by == Asks.By.USER) Waker.USER else Waker.OTHER)
        return true
    }

    /** The areas whose tap is about to be stored ([beforeTap]). */
    private val awaited: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * T625: [act] puts area [id] on the list unfinished and then taps it, which takes a while between the two: until it is over the area does not go on by
     * itself. Else a wake that falls between them fetched all of it without its tap, and the tap's own pass found nothing to do. Where no tap came of it, it goes
     * on by itself afterwards, and so it does after a kill: this is kept in memory.
     */
    fun <T> beforeTap(id: String, act: () -> T): T {
        awaited += id
        try {
            return act()
        } finally {
            awaited -= id
            if (asks.of(id) == null) wake("no tap came")
        }
    }

    /**
     * The user cancels area [id], a download or the refresh of a finished one: written into its record at once, so that no kill brings it back;
     * where that fails it holds for this process. Nothing but a tap takes it back. For a removed area only the pass ends. The roads rows that
     * its tap brought end with it ([end]).
     */
    fun cancel(id: String) {
        stop(id)
        end(id)
        wake("cancel")
    }

    /** T625: whether the blocks of area [id] are all here, whatever their age, but for tiles that it does not reach with its own shape. */
    private fun lacksNothing(id: String): Boolean {
        val s = sets() ?: return false
        val ground = OwnGround(s.areas[id]?.asked ?: return false)
        val src = source()
        val plan = plan(s, { null })
        return s.ownAsked(id).walk().all { (key, depth) -> plan.needTo(key, depth).let { it.state != BlockState.MISSING || src != null && atEdge(it, src.copyOf(key.layer), ground) } }
    }

    private fun stop(id: String) {
        cancels += id // before the pass is looked for: one that begins just now sees it
        try { areas.setCancelled(id, true) } catch (e: IOException) { trouble = said(e) }
        pass?.takeIf { it.area.id == id }?.stop(Reason.CANCELLED)
    }

    /** T619: the pass over [id] may not go on: the budget is used up. What came stays. */
    fun overBudget(id: String) {
        pass?.takeIf { it.area.id == id }?.stop(Reason.BUDGET)
    }

    /** Area [id] has left the list: its tap goes, with what that brought ([end]), and so does a cancel, which was that area's and no later one's with the same id. */
    fun removed(id: String) {
        pass?.takeIf { it.area.id == id }?.stop(Reason.GONE)
        end(id, left = true)
        cancels -= id
    }

    /**
     * The tap on [id] ends by a cancel or a Remove, or [only] that one, and with it the unfinished rows that it alone brought: cancelled, or they
     * would go on by themselves; their records first, so that a kill between the two is mended at the next start ([step]). One that another area's
     * tap brought too, and one asked for by itself, go on. [left]: it is on the list no more.
     */
    fun end(id: String, only: Asks.Tap? = asks.of(id), left: Boolean = false) {
        val rows = if (asks.of(id)?.atMs == only?.atMs) asks.brought(id) else emptyList()
        if (rows.isNotEmpty()) sets().let { s -> for (r in rows) if (s?.areas?.get(r)?.done != true) stop(r) }
        asks.end(id, only, left)
    }

    /**
     * The system wants it to stop, or [theUser] does: what is under way ends, nothing else begins, also between two areas, and a tap stays.
     * The run under way ends whatever wakes the loop meanwhile. The next begins only for the user's own act or, where the user did not stop it, for
     * the system's start of the job or the app's opening ([Waker]).
     */
    fun pause(theUser: Boolean = false) {
        synchronized(pauses) {
            if (theUser) byUser = true
            paused = true
            lifted = false
        }
        pass?.stop(Reason.PAUSED)
    }

    private val pauses = Any()
    @Volatile private var paused = false

    /** Since [pause] somebody woke the loop who may begin it again. */
    private var lifted = false

    /** The user stopped it, and did nothing since that begins it. */
    private var byUser = false

    /** The user opens the app: a new automatic refresh, each area once. What the user stopped or cancelled stays so. */
    fun opened() = anew("opened", Waker.JOB)

    /** A new day begins while the app stays open: the same, but it goes on after no stop. */
    fun newDay() = anew("a new day", Waker.OTHER)

    private fun anew(why: String, by: Waker) {
        synchronized(this) {
            openedMs = now()
            refreshed.clear()
            triedAgain.clear()
        }
        wake(why, by)
    }

    private var openedMs = 0L

    /** The areas the automatic refresh passed since [opened], and the held-back blocks it tried once more. */
    private val refreshed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val triedAgain: MutableSet<BlockKey> = ConcurrentHashMap.newKeySet()

    /** The areas cancelled in this process: a pass that has read the list already goes by it, and all do while the record could not be written. */
    private val cancels: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Blocks that failed just before a source went away: last in the next pass, so that one the source cannot give does not keep the others from coming. */
    private val late: MutableSet<BlockKey> = ConcurrentHashMap.newKeySet()

    /** The areas whose last pass a source that went away ended, with the count of such ends: behind the others, the longest ago first, so that one the source fails on for good does not keep the rest from their turn. */
    private val stalls: MutableMap<String, Int> = ConcurrentHashMap()
    private var stallCount = 0

    /** Why the last run broke off, where something threw outside an area's pass; null after one that did not. */
    @Volatile var trouble: String? = null
        private set

    @Volatile private var pass: Pass? = null

    /** The area at work. */
    val at: String? get() = pass?.area?.id

    /** Whether a run is under way or about to begin. */
    val busy: Boolean get() = coalescer.queued || running.isLocked

    /** Stopped by the system or the user: nothing goes on until one of those who may begin it wakes the loop ([Waker]). */
    val isStopped: Boolean get() = synchronized(pauses) { paused && !lifted }

    /** How [id] stands; null where the list cannot be read or there is no such area. */
    fun standing(id: String): AreaStanding? {
        val s = sets() ?: return null
        val a = s.areas[id] ?: return null
        val offers = source()?.let(::offersOf).orEmpty()
        val at = pass?.takeIf { it.area.id == id }
        val plan = at?.planNow(s) ?: plan(s, { offers[it.layer] })
        fun there(n: BlockNeed, all: BlockTiles): Int = plan.offer(n.key)?.let { o ->
            all.count - lacking(o.dataset + o.version.name?.let { "@$it" }.orEmpty(), n.key, n.depth).count { (z, x, y) -> all.has(BlockTiles.index(n.key, z, x, y)) }
        } ?: 0
        val ground = a.asked?.let(::OwnGround)
        return AreaStanding.of(s.ownAsked(id), plan, ::there, { isHeldBack(it, plan.offer(it)) }, ground = { ground!!.tiles(it.key, it.depth) }, known = { offers.isNotEmpty() }, speaks = a.done && a.pinned && !a.gated && a.settled, size = store::sizeOf, kept = { isKept(it, plan.offer(it)) },
            // T625: what the tap under way renews, or the next one would: a finished area's is an Update.
            renews = asks.of(id)?.update ?: if (a.done || asks.isUpdating(id)) true else null)
    }

    /** The blocks [id] asks for, with how each stands; empty where [standing] is null. */
    fun blocksOf(id: String): List<BlockNeed> {
        val s = sets()?.takeIf { id in it.areas } ?: return emptyList()
        val offers = source()?.let(::offersOf).orEmpty()
        val plan = plan(s, { offers[it.layer] })
        return s.ownAsked(id).walk().map { (key, depth) -> plan.needTo(key, depth) }.toList()
    }

    /** Whether [key] failed three runs in a row at the version its source has now. */
    fun isHeldBack(key: BlockKey): Boolean = isHeldBack(key, source()?.let(::offersOf)?.get(key.layer))

    /** For a debug route: [keys] are held back. */
    fun holdBack(keys: Collection<BlockKey>) {
        val offers = source()?.let(::offersOf).orEmpty()
        for ((layer, of) in keys.groupBy { it.layer }) offers[layer]?.let { ledger.holdBack(of, it.dataset, it.version) }
    }

    /**
     * By area that the automatic refresh keeps and that needs something: the local days it takes, today counted; also for one that this run has
     * passed. Empty where nothing is fetched automatically. It plans over all these areas: not for a thread that draws.
     */
    fun days(): Map<String, Int> = planned()?.second.orEmpty()

    /** What the automatic refresh would fetch now, with [days]; null without a server, unless [anyway], or without a list. Nothing begins. */
    fun planned(anyway: Boolean = false): Pair<BlockRefreshPlan, Map<String, Int>>? {
        val s = sets() ?: return null
        val src = source()?.takeIf { anyway || !it.public } ?: return null
        val allowance = day.allowance()
        val own = if (allowance.automatic) s.listing.areas.filter(::kept) else emptyList()
        val plan = refreshPlan(s, src, own, allowance, emptySet())
        val days = HashMap<String, Int>()
        for (step in plan.automatic) {
            // Planned once, under one of them. Which day it is matters only for what comes later than today.
            val of = if (step.day == 0) listOf(step.wantId) else own.map { it.id }.filter { it == step.wantId || s.ownAsked(it).depth(step.need.key) != null }
            for (id in of) days[id] = maxOf(days[id] ?: 0, step.day + 1)
        }
        return plan to days
    }

    /** The blocks and the overview that an area with [ask] asks for of the source in use. */
    fun asked(ask: AreaAsk): BlockSet = Blocks.wanted(listOf(ask), if (source()?.public == false) Blocks.ELEVATION_TOP else Blocks.TRUNK_TOP)

    /**
     * What a pass over all that [ask] wants would bring now, whether or not such an area is on the list: each block as deep as anyone who asks
     * wants it, as the pass fetches it. The bytes of the older blocks that go are theirs; those that come go by the size of the tiles that the blocks have
     * of this ground already ([TileSizes], T619). It looks at every block: not for a thread that draws.
     * T575: [instead]: it takes the place of that area, which asks for nothing then. T625: [update]: whether the pass renews what is only old by age ([tap]);
     * null: where nothing is lacking.
     */
    fun cost(ask: AreaAsk, instead: String? = null, update: Boolean? = null): LoopApp.Cost {
        val src = source() ?: return LoopApp.Cost(0L)
        val offers = offersOf(src)
        val own = asked(ask)
        val s = sets()
        val rest = s?.listing?.areas?.filter { it.id != instead }
        val wanted = if (instead == null) s?.wanted else rest?.let { l -> Blocks.wanted(l.mapNotNull { it.kept }, 0, 0) }
        val asked = if (instead == null) s?.asked else rest?.let { l -> Blocks.wanted(l.filter { it.id in s.asking }.mapNotNull { it.asked }, 0, 0) }
        val plan = BlockPlan(
            wanted?.plus(own) ?: own, 0L, now(), ::copies, { offers[it.layer] }, worse = { k -> offers[k.layer]?.let { ledger.worse(k, it.dataset) } },
            asked = asked?.plus(own) ?: own, builtMs = builtMs, givenUp = givenUp,
        )
        val ground = OwnGround(ask)
        val needs = own.walk().mapNotNull { (key, _) -> plan.need(key) }.toList()
        val renewsOld = update ?: needs.none { it.state == BlockState.MISSING && !atEdge(it, src.copyOf(it.key.layer), ground) }
        val estimates = BlockLayer.entries.associateWith { 0L }.toMutableMap()
        val sizes = TileSizes.Held()
        var replaces = 0L
        var renews = 0L
        var mapTiles = 0L
        var tiles = 0L
        var ofMaps = 0L
        for (n in needs) {
            val key = n.key
            if (n.state != BlockState.MISSING) store.sizeOf(n, sizes)
            if (n.state == BlockState.STALE && isKept(key, offers[key.layer])) continue // T583b
            if (n.byAge && !renewsOld) continue // T625
            if (n.state == BlockState.MET) {
                if (maps(key).any { it.completeTo(n.depth) } && store.copies(key).none { it.copy.completeTo(n.depth) }) ofMaps += lacking(src.copyOf(key.layer), key, n.depth).size
                continue
            }
            val come = if (asksAll(n, src)) BlockTiles.whole(key, n.depth).count else lacking(src.copyOf(key.layer), key, n.depth).size
            tiles += come
            estimates[key.layer] = estimates.getValue(key.layer) + bytesOf(n, src)
            if (key.layer == BlockLayer.MAP) mapTiles += come
            if (n.state != BlockState.MISSING) {
                replaces += store.files(key).filter { !it.staged }.sumOf { store.bytesOf(it) }
                renews += come
            }
        }
        val by = sizes.sizes()
        val bytes = estimates.mapValues { (l, n) -> by.of(l, n) }
        val adds = bytes.values.sum()
        return LoopApp.Cost(adds, replaces, elevationOnly = adds > 0L && mapTiles == 0L, mapTiles = mapTiles, tiles = tiles, ofMaps = ofMaps, mapBytes = bytes.getValue(BlockLayer.MAP), renews = renews)
    }

    /** T575: whether something that [ask] asks for is not in the blocks on the phone, whatever its age; also without a source. It looks at every block. */
    fun lacks(ask: AreaAsk): Boolean {
        val own = asked(ask)
        val plan = BlockPlan(own, 0L, now(), ::copies, { null })
        return own.walk().any { (key, depth) -> plan.needTo(key, depth).state == BlockState.MISSING }
    }

    // ---- The loop ----

    private val running = ReentrantLock()

    /**
     * One run, on the loop's thread: until nothing is left that may be done now. What throws ends it, or the area's pass, with the reason kept
     * ([trouble], [Ended.why]) and every tap where it was: the next wake tries again.
     */
    fun run() {
        running.lock()
        try {
            synchronized(pauses) { if (lifted) paused = false }
            if (paused) return releaseOnly()
            trouble = null
            pace?.begins()
            store.warm() // and what a kill left twice is gone
            val passed = HashSet<String>()
            while (step(passed)) Unit
            pace?.over(false)
        } catch (e: Exception) {
            trouble = said(e)
            pace?.over(true)
        } finally {
            running.unlock()
        }
    }

    /** While the loop is stopped nothing is fetched; what the user let go goes all the same, and the pace of the downloads hears nothing of it. */
    private fun releaseOnly() {
        if (releases.waiting.isEmpty()) return
        carried.clear()
        try { release() } catch (e: Exception) { trouble = said(e) }
    }

    private fun said(e: Throwable) = e.message ?: e.javaClass.simpleName

    /** The open releases, then one area. Whether another step may find something. */
    private fun step(passed: MutableSet<String>): Boolean {
        if (paused) return false
        val taps = asks.all // before the list: a tap takes the cancel out of the record first
        val s = sets() ?: return false
        carried.clear()
        release()
        ledger.retain({ it in s.areas }) { s.wanted.depth(it) != null }
        // A cancel that a kill cut short, after the record.
        for (t in taps) s.areas[t.area].let { if (it == null || it.cancelled) end(t.area, t, left = it == null) }
        for (id in taps.flatMapTo(HashSet()) { it.broughtBy }) s.areas[id].let { if (it == null || it.cancelled) end(id, taps.firstOrNull { t -> t.area == id }, left = it == null) }
        if (paused || pace?.shut == true) return false
        val src = source() ?: return false
        if (!src.ready()) return false
        val (area, tap, cause) = choosing.of { choose(s, src, passed) } ?: return false
        if (paused) return false
        passed += area.id
        if (!areas.began(area, tap, cause)) {
            if (tap != null) asks.drop(area.id, tap, unfinished = !area.done) // one made since stays
            return true
        }
        if (cause == Cause.REFRESH) refreshed += area.id
        val p = Pass(area, tap, cause, src)
        pass = p
        val end = try {
            if (paused) p.stop(Reason.PAUSED) // it came before there was a pass to stop
            p.run()
        } catch (e: Exception) {
            p.broken(e)
        } finally {
            pass = null
        }
        try { pace?.ended(area, end) } finally { areas.ended(area, end) } // T583a: the job of a pass ends with it
        // After the record: killed between the two, the tap finds nothing to fetch and goes at the next start. One made meanwhile stays.
        if (tap != null && end.reason == Reason.DONE && end.left == 0 && end.edges == 0) asks.drop(area.id, tap, done = end.heldBack == 0)
        val rests = end.reason in setOf(Reason.PAUSED, Reason.NETWORK, Reason.FULL, Reason.DISK, Reason.UNREADABLE)
        if (rests) refreshed -= area.id // goes on at the next wake
        if (end.reason == Reason.NETWORK) stalls[area.id] = ++stallCount else if (end.reason != Reason.PAUSED) stalls -= area.id
        // A few tiles that did not come may be all there is to it: the next area shows whether the source is away.
        return !rests || end.reason == Reason.NETWORK && !p.stalled
    }

    private val releasing = ReentrantLock()

    /** The entries looked at in this run: one that cannot be finished is not tried again before every block. */
    private val carried: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Carries the open releases out; beside a pass too, so that a Remove does not wait for one. */
    private fun release() {
        if (!releasing.tryLock()) return
        try {
            releases.work { e ->
                carried += e.name
                freeNamed(store, e, ::releasePlan, areas.lock)
            }
        } finally {
            releasing.unlock()
        }
    }

    private fun releasePlan(): BlockPlan = sets().let { s -> BlockPlan(s?.wanted, s?.listing?.count ?: 0L, now(), copies = { emptyList() }, offer = { null }, ownWanted = { s?.ownKept(it) }) }

    /**
     * Carries [e] out on the thread of its act's caller ([ReleaseLog.finish]), who must not hold the list's lock: [onChunk] hears how many tiles went, of
     * how many. Also while the loop is stopped, and beside a pass. What the disk refuses is left to the loop, which looks at the list again after
     * it, unless it was stopped. The tiles that went.
     */
    fun carry(e: ReleaseLog.Entry, onChunk: (deleted: Int, total: Int) -> Unit = { _, _ -> }): Int {
        var gone = 0
        releasing.lock()
        try {
            releases.finish(e) { freeNamed(store, it, ::releasePlan, areas.lock) { deleted, total -> gone = deleted; onChunk(deleted, total) } }
        } catch (x: IOException) {
            trouble = said(x)
        } finally {
            releasing.unlock()
        }
        wake("release")
        return gone
    }

    /** Why an area is passed. */
    enum class Cause {
        TAP,

        /** Unfinished, it goes on by itself: what is missing or worse, not what is only older. */
        RESUME,

        /** The automatic refresh. */
        REFRESH,

        /** Only to write down that nothing is needed: nobody is asked, whatever is found. */
        SILENT;

        companion object {
            /** Of a pass over [area] that asks its source. */
            fun of(area: LoopArea, tap: Asks.Tap?): Cause = if (tap != null) TAP else if (area.done) REFRESH else RESUME
        }
    }

    /** How long something took: the last time, the longest, how often. Told on the loop's thread only. */
    class Took {
        @Volatile private var last = 0.0
        @Volatile private var most = 0.0
        @Volatile private var times = 0

        fun <T> of(what: () -> T): T {
            val from = System.nanoTime()
            val got = what()
            last = (System.nanoTime() - from) / 1e6
            most = maxOf(most, last)
            times++
            return got
        }

        fun json(): Map<String, Any?> = linkedMapOf("lastMs" to last, "mostMs" to most, "times" to times)
    }

    /** [choose], and in it [unsettled], which plans the blocks of each area not settled yet. */
    val choosing = Took()
    val settling = Took()

    private data class Choice(val area: LoopArea, val tap: Asks.Tap?, val cause: Cause)

    /** Whose turn it is: the taps, that of the area under the map's middle first; then what goes on by itself; then the automatic refresh. */
    private fun choose(s: Sets, src: LoopSource, passed: Set<String>): Choice? {
        fun may(a: LoopArea) = a.open && a.id !in passed
        val under = focus()
        val open = asks.all.filter { t -> t.area !in passed && s.areas[t.area]?.let { mayAsk(it, t.by == Asks.By.USER) } == true && (!src.public || asks.left(t.area, HOST)) }
        // T573b: what an area's tap brought gets what the area leaves of the grant.
        val turns = if (src.public) open.filter { it.with != null }.associateWith { turnOf(it, open, s, passed) } else emptyMap()
        tell(turns)
        val taps = open.filter { turns[it]?.waits != true }
        taps.minWithOrNull(compareBy({ stalls[it.area] ?: 0 }, { it.area !in under }))?.let { return Choice(s.areas.getValue(it.area), it, Cause.TAP) }
        if (src.public) return unsettled(s, src, passed)
        s.listing.areas.filter { may(it) && !it.done && it.resumes && it.pinned && it.id !in cancels && it.id !in awaited }.minWithOrNull(compareBy({ stalls[it.id] ?: 0 }, { it.want.createdAt }, { it.id }))?.let { return Choice(it, null, Cause.RESUME) }
        val allowance = day.allowance()
        if (!allowance.automatic) return unsettled(s, src, passed)
        val own = s.listing.areas.filter { kept(it) && it.id !in passed && it.id !in refreshed }
        if (own.isEmpty()) return unsettled(s, src, passed)
        val plan = refreshPlan(s, src, own, allowance, under)
        val full = day.reached()
        return plan.automatic.filter { !full || it.bytes == 0L }.minByOrNull { stalls[it.wantId] ?: 0 }?.let { Choice(s.areas.getValue(it.wantId), null, Cause.REFRESH) } ?: unsettled(s, src, passed)
    }

    /** Whether a roads row waits for the area whose tap brought it, and why; [said] of it for the log. */
    private enum class Turn(val waits: Boolean, val said: (area: String) -> String) {
        AREA_FIRST(true, { "its area $it goes first" }),

        /** T573c: nothing but the mover keeps the area from its turn ([LoopArea.gated]), which wakes the loop when it has passed it, however it ends. */
        MOVER(true, { "the mover still has its area $it" }),
        NO_TAP(false, { "no tap asks for its area $it now" }),
        PASSED(false, { "its area $it had its turn in this run" }),
        CLOSED(false, { "its area $it may not be asked for" }),
    }

    /** How it is with the row of [tap], one of [open], which came with an area: at the public source, where the two share a grant. */
    private fun turnOf(tap: Asks.Tap, open: List<Asks.Tap>, s: Sets, passed: Set<String>): Turn {
        val id = tap.with!!
        if (open.any { it.area == id }) return Turn.AREA_FIRST
        val of = asks.of(id) ?: return Turn.NO_TAP
        if (id in passed) return Turn.PASSED
        val a = s.areas[id]
        val held = a != null && a.gated && a.asked != null && (of.by == Asks.By.USER || a.done || !a.cancelled)
        return if (held && asks.left(id, HOST)) Turn.MOVER else Turn.CLOSED
    }

    /** What [told] heard last, by row. On the loop's thread only. */
    private val saidOf = HashMap<String, String>()

    private fun tell(turns: Map<Asks.Tap, Turn>) {
        saidOf.keys.retainAll(turns.keys.mapTo(HashSet()) { it.area })
        for ((t, turn) in turns) {
            val said = "row ${t.area} ${if (turn.waits) "waits" else "may go"}: ${turn.said(t.with!!)}"
            if (saidOf.put(t.area, said) != said) told(said)
        }
    }

    /** Whether the automatic refresh keeps [a]. */
    private fun kept(a: LoopArea) = a.open && a.done && a.pinned && !a.cancelled && a.refreshes && a.id !in cancels

    private fun refreshPlan(s: Sets, src: LoopSource, of: List<LoopArea>, allowance: RefreshAllowance, under: Set<String>): BlockRefreshPlan {
        val offers = offersOf(src)
        val blocks = plan(s, { offers[it.layer] })
        return BlockRefreshPlan.plan(
            BlockRefreshInput(
                of.map { it.want }, { w -> s.ownAsked(w.id).plus(BlockSet.of(olderAbove(s, w.id, blocks).map { it.key })) }, blocks,
                heldBack = { isHeldBack(it, offers[it.layer]) },
                bytes = { n -> bytesOf(n, src) }, focus = under, trips = trips(), trigger = RefreshTrigger.Open, mode = RefreshMode.SERVER, allowance = allowance,
                nowMs = now(), versionSeenMs = versionSeenMs(), heldBackTried = triedAgain,
            ),
        )
    }

    /**
     * A finished area that needs nothing any more of what it reaches itself, and was not told so: a kill came just before, or an older app
     * fetched less beyond its edge. Its pass asks for nothing.
     */
    private fun unsettled(s: Sets, src: LoopSource, passed: Set<String>): Choice? = settling.of {
        val offers = offersOf(src)
        s.listing.areas.firstOrNull { a ->
            a.open && a.done && a.pinned && !a.settled && a.id !in passed && plan(s, { offers[it.layer] }).let { p ->
                val ground = OwnGround(a.asked!!)
                s.ownAsked(a.id).walk().all { (k, _) -> p.need(k).let { it != null && (it.state == BlockState.MET || atEdge(it, src.copyOf(k.layer), ground)) } }
            }
        }?.let { Choice(it, null, Cause.SILENT) }
    }

    /** Whether [n] lacks tiles of [copy], and none that lies on [ground]: as [AreaStanding.edges] counts. */
    private fun atEdge(n: BlockNeed, copy: String, ground: OwnGround): Boolean =
        n.state == BlockState.MISSING && lacking(copy, n.key, n.depth).let { l -> l.isNotEmpty() && l.none { (z, x, y) -> ground.has(z, x, y) } }

    /** What [n] costs of the network: nothing for a tile that the phone has, loose or kept aside. */
    private fun bytesOf(n: BlockNeed, src: LoopSource): Long {
        return if (asksAll(n, src)) BlockRefreshPlan.estimate(n) else lacking(src.copyOf(n.key.layer), n.key, n.depth).sumOf { (z, _, _) -> AreaManifest.estimate(n.key.layer.route, z) }
    }

    /** Whether the tiles that the phone has of this copy are asked for again: only their age says that they are older. */
    private fun asksAll(n: BlockNeed, src: LoopSource) = n.state == BlockState.STALE && '@' !in src.copyOf(n.key.layer)

    /**
     * How often a block was gathered in a pass and how often that [failed]; [at]: how many answers had come at the first failure; [answered]: the
     * source itself said no to each tile that failed in one of them ([Fetch.Unavailable.reached]); [sure]: it is the block, whatever the network.
     */
    private class Tries(var gathered: Int = 0, var failed: Int = 0, var at: Int = 0, var answered: Boolean = false, var sure: Boolean = false) {
        /** Whether anything was heard of the source at or after the first failure, [answers] having come by now: else it may just be away. */
        fun heard(answers: Int) = sure || answered || answers > at
    }

    /**
     * The blocks of one area, from one source, for one [cause]; [tap] with [Cause.TAP]. What the source
     * announces is taken once, at the beginning; a block is judged again just before it is asked for, and after it came.
     */
    private inner class Pass(val area: LoopArea, val tap: Asks.Tap?, val cause: Cause, val src: LoopSource) {
        private val auto = cause == Cause.REFRESH
        private val offers = offersOf(src)

        /** A cause dated while the clock was behind the app's build says nothing of what was fetched before it, once the clock is right. */
        private val since = (tap?.atMs ?: if (auto && openedMs > 0L) openedMs else now()).let { if (it < builtMs) maxOf(it, now().takeIf { n -> n >= builtMs } ?: it) else it }

        private val stopped = AtomicReference<Reason>()
        @Volatile private var why: String? = null
        @Volatile private var grantSpent = false
        @Volatile private var dayOver = false
        @Volatile private var looseLeft = false
        private val fetched = AtomicInteger()
        private val failedTiles = AtomicInteger()
        private val replaced = AtomicInteger()

        /** The blocks of which a tile did not come, and it was not the source that said so. */
        private val unheard: MutableSet<BlockKey> = ConcurrentHashMap.newKeySet()
        @Volatile private var lastFailure: String? = null

        /** Tiles in a row that did not come, and how many answers there were. */
        private val inARow = AtomicInteger()
        private val answers = AtomicInteger()

        /** T628: when a tile was first not asked for, as the source was marked down, with no answer of it since; 0: none. */
        private val awaySince = AtomicLong()

        /** By layer: the tiles that the source itself refused, and those it answered. */
        private val refused = BlockLayer.entries.associateWith { AtomicInteger() }
        private val gave = BlockLayer.entries.associateWith { AtomicInteger() }

        /** So many did not come in a row that the source is taken to be away. */
        @Volatile var stalled = false
            private set

        private val tries = ConcurrentHashMap<BlockKey, Tries>()

        /** T583b: what the server's listing said of a block, asked while the source gave [copy]. */
        private inner class Heard(val copy: String, val depth: Int, val of: BlockListing.Of) {
            fun known(tiles: Map<Int, BlockTile> = emptyMap(), atMs: Long = 0L, keeps: Boolean = false, old: BlockGroup? = null) =
                BlockGather.Known(copy, of.group.record(), tiles, atMs, keeps, of.hash, depth, old?.record().orEmpty())
        }

        private val heard = ConcurrentHashMap<BlockKey, Heard>()

        /** The source answers no such asks, or not now: the rest of the pass is as with an older server. */
        @Volatile private var noListing = src.public

        /** The blocks that stay as they are though the source has another version: asked for again at the next refresh. */
        private val spared: MutableSet<BlockKey> = ConcurrentHashMap.newKeySet()

        /** The tiles of a block that the server listed with a hash: that it has none of one of them is no answer then. */
        private val there = ConcurrentHashMap<BlockKey, Set<Int>>()

        private val gather = BlockGather(
            store, held, wanted = { sets().let { BlockGather.Wanted(it?.wanted, it?.listing?.count ?: 0L) } }, copyOf = src::copyOf, fetch = ::fetch, dropLoose = dropLoose,
            elevationDeepest = { src.elevationDeepest }, dateOf = dateOf, room = room, now = now, takes = src::takes, before = before, judge = ::judge,
        )

        fun planNow(s: Sets?): BlockPlan = plan(s, { offers[it.layer] }, since)

        fun stop(r: Reason, text: String? = null) {
            if (stopped.compareAndSet(null, r)) why = text
            gather.stop()
        }

        fun run(): Ended {
            var rounds = if (cause == Cause.SILENT) ROUNDS - 1 else 0 // what it finds lacking it leaves
            while (stopped.get() == null && rounds++ < ROUNDS) {
                val todo = (needs().orEmpty().filter { (n, back) -> !back || auto && triedAgain.add(n.key) }.map { it.first } + above()).filter { mayTry(it.key) }
                if (todo.isEmpty()) break
                compared(todo)
                if (grantSpent || dayOver) break
            }
            if (stopped.get() == null) endGivenUp()
            if (!area.settled && stopped.get() == null) tidy()
            gather.awaitClosed()
            val rest = needs()
            val failed = rest.orEmpty().mapNotNull { (n, _) -> tries[n.key]?.takeIf { it.failed > 0 }?.let { n.key to it } }
            // Too few tiles were left for the stall, and nothing came after them: the source may be away as well.
            if (!grantSpent && !dayOver && failed.any { (_, t) -> !t.heard(answers.get()) }) stop(Reason.NETWORK, lastFailure)
            val away = stopped.get() == Reason.NETWORK
            for ((key, t) in failed) {
                // Tried once more, or the stall left no time for it. What the source itself refused counts however much of it there was: else the
                // same tiles were asked for at every wake without end. An outage holds nothing back, whatever the host's words for it.
                val counts = if (t.answered) t.failed >= 2 || stalled else !away && t.failed >= 2 && t.heard(answers.get())
                if (t.sure || counts) offers[key.layer]?.let { ledger.failed(key, it.dataset, it.version) }
                if (away) late += key
            }
            // Counted over both layers: few of an area's tiles may be elevation, and the stall comes before either has so many by itself.
            val refusing = BlockLayer.entries.filter { refused.getValue(it).get() > 0 && gave.getValue(it).get() == 0 }
            if (rest != null && refusing.sumOf { refused.getValue(it).get() } >= STALL_TILES) for (l in refusing) offers[l]?.let { o ->
                if (ledger.refusedAll(area.id, o.dataset, o.version) >= BlockLedger.HOLD_BACK_RUNS) ledger.holdBack(rest.map { it.first.key }.filter { it.layer == l }, o.dataset, o.version)
            }
            val ground = OwnGround(area.asked!!)
            val (beyond, own) = rest.orEmpty().map { it.first }.partition { atEdge(it, src.copyOf(it.key.layer), ground) }
            fun held(n: BlockNeed) = isHeldBack(n.key, offers[n.key.layer])
            val back = own.count(::held)
            val reason = stopped.get() ?: if (grantSpent) Reason.GRANT else if (dayOver) Reason.DAY else Reason.DONE
            return Ended(reason, tap, rest?.let { own.size - back }, back, fetched.get(), failedTiles.get(), replaced.get(), looseLeft, why, silent = cause == Cause.SILENT, edges = beyond.count { !held(it) })
        }

        /** The end of a pass that [e] was thrown out of; every block it had open is closed. */
        fun broken(e: Exception) = Ended(if (e is IOException) Reason.DISK else Reason.FAULT, tap, null, 0, fetched.get(), failedTiles.get(), replaced.get(), looseLeft, said(e), silent = cause == Cause.SILENT)

        /**
         * The blocks of a dataset the user gave up go with the commit of what takes their place; a kill between the two left them, and nobody
         * else looks for another dataset's copy. Only where a saved block of another has all that any area wants, reads back whole and is safe on the disk.
         */
        private fun endGivenUp() {
            val s = goesOn() ?: return
            for ((key, _) in s.ownAsked(area.id).walk()) {
                val theirs = offers.getValue(key.layer).dataset
                val (old, rest) = store.files(key).filter { !it.staged }.partition { it.meta.dataset != theirs && givenUp(it.copy) }
                if (old.isEmpty()) continue
                val all = BlockTiles.whole(key, s.wanted.depth(key) ?: continue)
                if (rest.any { (all - store.tilesOf(it)).count == 0 && store.content(it) != null && store.secured(it) }) store.delete(old.map { it.id })
            }
        }

        /** The loose copies of what a block of this area holds go, where a kill kept them: looked for once, before the area counts as in blocks. */
        private fun tidy() {
            val s = goesOn() ?: return
            for ((key, depth) in s.ownAsked(area.id).walk()) {
                val copy = src.copyOf(key.layer)
                val tiles = ArrayList<Triple<Int, Int, Int>>()
                BlockTiles.forEach(key, depth) { z, x, y -> tiles += Triple(z, x, y) }
                if (held.loose.hasEach(copy, tiles, key.layer.ext).none { it }) continue
                val all = BlockTiles.whole(key, depth)
                // Asks nobody: a saved file has it all.
                if (store.files(key).any { !it.staged && it.copyName == copy && (all - store.tilesOf(it)).count == 0 } && gather.gather(BlockWant(key, all)).looseLeft) looseLeft = true
            }
        }

        private fun mayTry(key: BlockKey) = tries[key]?.let { it.failed < 2 && it.gathered < ROUNDS } ?: true

        /** The sets, where the pass may go on: the area is still to be asked for, and its tap was not taken back. */
        private fun goesOn(): Sets? {
            val s = sets()
            val a = s?.areas?.get(area.id)
            when {
                s == null -> stop(Reason.UNREADABLE)
                a == null || !a.askable -> stop(Reason.GONE)
                tap != null -> if (asks.of(area.id) != null) return s else stop(Reason.CANCELLED)
                cause != Cause.SILENT && (a.cancelled || a.id in cancels) -> stop(Reason.CANCELLED)
                else -> return s
            }
            return null
        }

        /** What this area needs now, in the order it is asked for, each with whether it is held back; null: not known. */
        private fun needs(): List<Pair<BlockNeed, Boolean>>? {
            val s = goesOn() ?: return null
            val plan = planNow(s)
            val own = s.ownAsked(area.id)
            val all = own.walk().mapNotNull { (k, _) -> plan.need(k) }.filter(::isDue).toList()
            return all.sortedWith(order(own, plan)).map { it to isHeldBack(it.key, offers[it.key.layer]) }
        }

        /** What there is to renew of the overview above, last of all. */
        private fun above(): List<BlockNeed> = if (cause != Cause.TAP && !auto) emptyList() else goesOn()?.let { olderAbove(it, area.id, planNow(it)) }.orEmpty().filter(::isDue)

        /** Whether this pass sees to [n]. T625: what is only old by age it leaves, unless the tap was an Update's. */
        private fun isDue(n: BlockNeed) = n.state != BlockState.MET && (n.state != BlockState.STALE || cause != Cause.RESUME && n.key !in spared && (tap == null || tap.update || !n.byAge))

        /** T583b: [through] with the server's listing asked for first. What it is still working out is looked at last, and waited for so often at most. */
        private fun compared(todo: List<BlockNeed>) {
            var waits = listed(todo)
            through(todo.filter { it.key !in waits })
            repeat(PENDING_ASKS) {
                if (waits.isEmpty()) return
                pause(waits.values.max())
                if (stopped.get() != null || dayOver || goesOn() == null) return
                val rest = todo.filter { it.key in waits }
                waits = listed(rest)
                through(rest.filter { it.key !in waits })
            }
            spared += waits.keys
        }

        /** Waits [ms], or until the pass is stopped; false then. */
        private fun pause(ms: Long): Boolean {
            var left = ms
            while (left > 0L && stopped.get() == null) {
                wait(minOf(left, PAUSE_STEP_MS))
                left -= PAUSE_STEP_MS
            }
            return stopped.get() == null
        }

        /**
         * T583b: asks the server for its listing of those of [todo] that would be asked for and have none yet; of a block that is only missing it says
         * what its tiles come from, which is kept for its first refresh. The older ones that are still being worked out, each with the ms to wait.
         */
        private fun listed(todo: List<BlockNeed>): Map<BlockKey, Long> {
            if (noListing || cause == Cause.SILENT || auto && day.reached()) return emptyMap()
            val waits = HashMap<BlockKey, Long>()
            val ask = todo.filter { n -> heard[n.key].let { it == null || it.of.pending && n.state == BlockState.STALE } && lacking(src.copyOf(n.key.layer), n.key, n.depth).isNotEmpty() }
            for ((at, needs) in ask.groupBy { it.key.layer to BlockListing.depth(it.key, it.depth) }) for (some in needs.chunked(BlockListing.MOST)) {
                if (stopped.get() != null) return waits
                val (layer, depth) = at
                val copy = src.copyOf(layer) // before the ask: what it answers is of this version or a later one
                if ('@' !in copy) continue
                val got = src.listing(layer, depth, some.map { it.key }, ::pause) ?: return emptyMap<BlockKey, Long>().also { unlisted() }
                for (n in some) got.blocks[n.key]?.let {
                    heard[n.key] = Heard(copy, depth, it)
                    if (it.pending && n.state == BlockState.STALE) waits[n.key] = got.retryAfterMs
                }
            }
            return waits
        }

        /** Nothing more is asked in this pass. What a good answer said of a block holds. */
        private fun unlisted() {
            noListing = true
            heard.values.removeIf { it.of.pending }
        }

        /** T583b: the block of [n] that the source's dataset gave before, whole; null: another source's, a file's, or one that lacks something. */
        private fun ownOf(n: BlockNeed, offer: SourceOffer) =
            store.files(n.key).filter { !it.staged && it.meta.origin == BlockOrigin.SOURCE && it.meta.dataset == offer.dataset && it.copy.completeTo(n.depth) }.maxByOrNull { it.fetchedAtMs }

        /** T583b: what is known of the older block of [n] before it is gathered; null: it stays as it is ([spared]). */
        private fun compare(n: BlockNeed, offer: SourceOffer): Compared? {
            val key = n.key
            there -= key
            // No good answer: whole, as from an older server; but not one of which the source said at this very version that it has only older data.
            val h = heard[key] ?: return if (isKept(key, offer)) null else Compared(null)
            val own = ownOf(n, offer) ?: return Compared(h.known()) // nothing to compare: all of the server's is fetched
            val stored = BlockGroup.of(own.meta)
            val whole = Compared(h.known(old = stored))
            val at = now()
            var mine: Map<Int, BlockTile>? = null
            fun hashed() = mine ?: store.content(own)?.hashed(n.depth)?.also { mine = it }
            val old = key.layer == BlockLayer.ELEVATION && BlockClock(at, builtMs).isOld(own.fetchedAtMs, key.layer.maxAgeMs)
            return when (Refresh.compare(h.of, stored, old) { hashed()?.let(::blockHash) }) {
                Refresh.WHOLE -> whole
                Refresh.KEEP -> null
                Refresh.SAME -> Compared(h.known(hashed() ?: return whole, if (own.fetchedAtMs < at) at else at + 1, old = stored))
                Refresh.UNCHANGED -> {
                    val all = BlockTiles.whole(key, n.depth)
                    val c = store.content(own)?.takeIf { (all - it.held).count == 0 } ?: return whole
                    Compared(h.known(c.tiles.filterKeys(all::has), own.fetchedAtMs + 1, keeps = true, old = stored)) // later than the file it takes the place of
                }
                Refresh.TILES -> {
                    if (noListing) return whole
                    val tiles = hashed() ?: return whole
                    val copy = src.copyOf(key.layer)
                    val got = src.listing(key, n.depth, ::pause) ?: return whole.also { unlisted() }
                    // The server may have changed since its first answer: this one counts.
                    if (got.group.version == null || got.group.isOlderThan(stored)) return null
                    there[key] = got.tiles.keys
                    val same = tiles.filter { (i, t) -> t.hash.let { if (it == null) got.none.has(i) else got.tiles[i]?.contentEquals(it) == true } }
                    Compared(BlockGather.Known(copy, got.group.record(), same, at, hash = h.of.hash.takeIf { got.group == h.of.group }, depth = n.depth, old = stored?.record().orEmpty()))
                }
            }
        }

        private inner class Compared(val known: BlockGather.Known?)

        /**
         * The trunk first, so that the whole area is there coarsely; what is missing before what is only older; from the square under
         * the map's middle outwards, a map block and then the elevation under it. What is older: the one fetched longest ago first.
         */
        private fun order(own: BlockSet, plan: BlockPlan): Comparator<BlockNeed> {
            fun square(k: BlockKey) = (k.z - BlockLayer.MAP.root).coerceAtLeast(0).let { k.x shr it to (k.y shr it) }
            val middle = view()?.takeIf { (x, y) -> own.has(BlockKey(BlockLayer.MAP, BlockLayer.MAP.root, x, y), BlockLayer.MAP.root) } ?: run {
                val roots = own.walk().filter { !it.first.isTrunk }.map { square(it.first) }.toList()
                if (roots.isEmpty()) 0 to 0 else (roots.minOf { it.first } + roots.maxOf { it.first }) / 2 to (roots.minOf { it.second } + roots.maxOf { it.second }) / 2
            }
            val seen = HashMap<BlockKey, Long>()
            fun checked(k: BlockKey) = seen.getOrPut(k) { plan.copies(k).maxOfOrNull { it.fetchedAtMs } ?: 0L }
            fun far(k: BlockKey) = square(k).let { (x, y) -> (x - middle.first).toLong().let { it * it } + (y - middle.second).toLong().let { it * it } }
            return compareBy<BlockNeed>(
                { it.key in late }, { it.state == BlockState.STALE }, { !it.key.isTrunk }, { if (it.key.isTrunk) it.key.z else 0 }, { if (it.state == BlockState.STALE) checked(it.key) else 0L },
                { if (it.key.isTrunk) 0L else far(it.key) }, { square(it.key).second }, { square(it.key).first }, { it.key.layer.ordinal }, { it.key.y }, { it.key.x },
            )
        }

        /** Looks at [todo] in turn, [parallel] at once; what one throws is thrown here, once the others are closed. */
        private fun through(todo: List<BlockNeed>) {
            val next = todo.iterator()
            val error = AtomicReference<Throwable>()
            fun take(): BlockNeed? = synchronized(next) { if (error.get() != null || stopped.get() != null || !next.hasNext()) null else next.next() }
            fun work() {
                try {
                    while (true) look((take() ?: break).key)
                } catch (e: Throwable) {
                    if (error.compareAndSet(null, e)) gather.stop()
                }
            }
            if (parallel == 1) work() else (1..minOf(parallel, todo.size)).map { thread(name = "area-blocks", isDaemon = true) { work() } }.forEach { it.join() }
            error.get()?.let { throw it }
        }

        private fun look(key: BlockKey) {
            if (releases.waiting.any { it.name !in carried }) release()
            val s = goesOn() ?: return
            val need = planNow(s).need(key)?.takeIf(::isDue) ?: return // met meanwhile, or let go
            if (s.isAbove(area.id, key) && need.state == BlockState.MISSING) return // only what is there is renewed
            val offer = offers.getValue(key.layer)
            val anew = need.state == BlockState.STALE && offer.version.name == null
            val lacks = anew || lacking(src.copyOf(key.layer), key, need.depth).isNotEmpty()
            if (lacks && cause == Cause.SILENT) return // it needs something after all: for whoever may ask
            if (lacks && auto && day.reached()) { dayOver = true; return }
            if (lacks && bounded(key.layer) && !asks.left(area.id, HOST)) { grantSpent = true; return }
            val want = BlockWant(key, BlockTiles.whole(key, need.depth))
            if (need.state == BlockState.MISSING && lacks) for (p in src.peers) {
                val e = src.during { gather.gather(want, p) }
                if (ended(key, e, offer, ofPeer = true)) return
                if (planNow(sets()).need(key)?.state == BlockState.MET) return
            }
            val known = when {
                anew || !lacks && need.state != BlockState.STALE -> null
                // All of it lies on the phone, of a pass that was stopped or of the map's own asking: the listing was not asked for it.
                !lacks -> ownOf(need, offer)?.let { BlockGroup.of(it.meta) }.let { g -> heard[key]?.known(old = g) ?: BlockGather.Known(src.copyOf(key.layer), old = g?.record().orEmpty()) }
                need.state != BlockState.STALE -> heard[key]?.known()
                else -> {
                    val c = compare(need, offer)
                    if (c == null) spared += key
                    // What the server is still working out may be newer: that is said on.
                    ledger.kept(key, offer.dataset, offer.version.takeIf { c == null && heard[key]?.of?.pending != true })
                    if (c == null || stopped.get() != null) return
                    c.known
                }
            }
            val had = store.files(key).any { !it.staged }
            val e = src.during { gather.gather(want, since = if (anew) maxOf(1L, since) else 0L, known = known) }
            if (e.state == BlockGather.State.COMMITTED && had) replaced.incrementAndGet()
            ended(key, e, offer, ofPeer = false)
        }

        /** Writes down what became of [key]; true where the pass is over. */
        private fun ended(key: BlockKey, e: BlockGather.End, offer: SourceOffer, ofPeer: Boolean): Boolean {
            fetched.addAndGet(e.fetched)
            if (e.looseLeft) looseLeft = true
            val t = tries.getOrPut(key) { Tries() }
            if (!ofPeer) t.gathered++
            val unanswered = !ofPeer && unheard.remove(key)
            when (e.state) {
                BlockGather.State.COMMITTED -> {
                    ledger.committed(key, offer.dataset)
                    late -= key
                }
                BlockGather.State.DROPPED -> e.note?.let { ledger.refused(key, it) }
                BlockGather.State.STAGED -> if (e.failed > 0 && !ofPeer) {
                    if (t.failed++ == 0) t.at = answers.get()
                    if (!unanswered) t.answered = true
                }
                BlockGather.State.FULL -> stop(Reason.FULL)
                BlockGather.State.FAILED -> {
                    t.failed++
                    t.sure = true
                    stop(Reason.DISK, e.why)
                }
                BlockGather.State.HELD, BlockGather.State.STOPPED -> Unit
            }
            // Looked at as often as a pass may and still not met, though no tile failed: held back like one that fails.
            if (!mayTry(key) && t.failed == 0 && stopped.get() == null) {
                t.failed++
                t.sure = true
            }
            return stopped.get() != null
        }

        /** Whether what came is written. Its own version is judged, which the source may have moved on to since the pass began. */
        private fun judge(key: BlockKey, arrived: BlockCopy): CommitAct {
            val offer = offers.getValue(key.layer).let { if (it.dataset == arrived.dataset) it.copy(version = arrived.version) else it }
            return plan(sets(), { offer }).commit(key, arrived)
        }

        private fun bounded(layer: BlockLayer) = src.public && layer == BlockLayer.MAP

        private fun fetch(tiles: List<BlockGather.Tile>, answer: (BlockGather.Tile, Fetch) -> Boolean) {
            val going = AtomicBoolean(true)
            fun one(t: BlockGather.Tile) {
                if (!going.get()) return
                val f = ask(t)
                if (f == null || !answer(t, f)) going.set(false)
            }
            if (pool == null) return tiles.forEach(::one)
            val sent = ArrayList<Future<*>>()
            var error: Throwable? = null
            try {
                for (t in tiles) sent += pool.submit { one(t) }
            } catch (e: Throwable) {
                going.set(false)
                error = e
            }
            // Every answer is in before the block is closed.
            for (f in sent) try { f.get() } catch (e: Throwable) { going.set(false); if (error == null) error = e }
            error?.let { throw it }
        }

        /** T583b: whether [f] says that there is no tile where the server has just listed one, at the same version: a block is not made less for that. */
        private fun isGone(t: BlockGather.Tile, f: Fetch) = (f is Fetch.Missing || f is Fetch.Hit && f.bytes.isEmpty()) && there[t.key]?.contains(t.index) == true && src.copyOf(t.key.layer) == t.copy

        private fun answer(t: BlockGather.Tile): Fetch = try {
            asTile(t.key.layer, src.get(t)).let { f -> if (isGone(t, f)) Fetch.Unavailable("the server lists this tile and gave none", reached = true) else f }
        } catch (e: Exception) {
            Fetch.Unavailable(e.message ?: e.javaClass.simpleName)
        }

        /** T628: waits out the mark that [skip] tells of. False: the pass is over, or ends here, the source having been away for too long. */
        private fun outwaits(skip: Fetch.Unavailable): Boolean {
            val at = now()
            val since = awaySince.updateAndGet { if (it == 0L || it > at) at else it } // a clock set back begins anew
            val left = since + MOST_AWAY_MS - at
            if (left > 0L) return pause((skip.awayMs ?: 0L).coerceIn(1L, left))
            stalled = true
            stop(Reason.NETWORK, skip.reason)
            return false
        }

        /** The answer for [t], or null where it may not be asked for: the pass is stopped, or the grant does not cover it. */
        private fun ask(t: BlockGather.Tile): Fetch? {
            if (stopped.get() != null || cause == Cause.SILENT) return null
            val layer = t.key.layer
            if (bounded(layer) && !asks.take(area.id, HOST)) {
                grantSpent = true
                return null
            }
            var f = answer(t)
            while (f is Fetch.Unavailable && !f.asked) {
                if (!outwaits(f)) return null
                f = answer(t)
            }
            if (f is Fetch.Hit && !f.cached || f is Fetch.Missing || f is Fetch.Unavailable && (f.reached || src.nearby && f.awayMs == null)) awaySince.set(0L)
            if (f is Fetch.Hit && !f.cached) {
                val n = f.bytes.size.toLong()
                if (bounded(layer)) asks.got(area.id, HOST, n) else if (tap != null) asks.counted(area.id, if (src.public) ELEVATION_HOST else SERVER, n)
                if (auto) day.count(n)
            }
            if (f is Fetch.Unavailable && t.key.isTrunk && sets()?.isAbove(area.id, t.key) == true) return f // it says nothing of what the area needs
            if (f is Fetch.Unavailable) {
                if (f.reached) refused.getValue(layer).incrementAndGet() else unheard += t.key
                lastFailure = f.reason
                val all = failedTiles.incrementAndGet()
                if (inARow.incrementAndGet() >= STALL_TILES) {
                    stalled = true
                    stop(Reason.NETWORK, f.reason)
                } else if (all >= MAX_FAILED_TILES) stop(Reason.FAILING, f.reason)
            } else {
                inARow.set(0)
                answers.incrementAndGet()
                // At the first one: a kill later in the pass does not lose it.
                if (!(f is Fetch.Hit && f.cached) && gave.getValue(layer).getAndIncrement() == 0) offers[layer]?.let { ledger.gave(area.id, it.dataset) }
            }
            return f
        }
    }

    companion object {
        /** The hosts a tap's spending is kept by ([Asks.Tap.spent]); only the first bounds anything. */
        const val HOST = "map"
        const val ELEVATION_HOST = "elevation"
        const val SERVER = "server"

        /** How often one block is gathered in a pass at most: once, once more after a failure or a deeper want, and what grew old meanwhile. */
        const val ROUNDS = 4

        /** T151's stall: so many tiles in a row that do not come, or so many in all, end the pass. */
        const val STALL_TILES = 48
        const val MAX_FAILED_TILES = 512

        /** T628: a pass waits so long in a row for a source that is marked down: its marks of 5, 10 and 20 s, and short for someone who watches. */
        const val MOST_AWAY_MS = 60_000L

        /** T583b: how often a pass asks again for what the server is still working out. */
        const val PENDING_ASKS = 3
        private const val PAUSE_STEP_MS = 250L
    }
}
