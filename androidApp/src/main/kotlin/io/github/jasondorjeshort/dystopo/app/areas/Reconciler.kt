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
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.RefreshMode
import io.github.jasondorjeshort.dystopo.areas.RefreshTrigger
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.Want
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

    /** Whether the loop may ask for it at all. */
    val open: Boolean get() = asked != null && !gated && (done || !cancelled)
}

/** T573a: the area list, as the loop needs it. */
internal interface LoopAreas {
    /** What the list is read and changed under. */
    val lock: Any

    /** Every area; null while any part of the list cannot be read. */
    fun list(): Listing?

    /**
     * A pass over [area] is about to begin, for [tap] or by itself: its record says so, one that may be cleared is pinned. False: refused (the
     * budget), and its row says why.
     */
    fun began(area: LoopArea, tap: Asks.Tap?): Boolean

    /** The pass is over. A record is written only where it differs. */
    fun ended(area: LoopArea, end: Reconciler.Ended)

    /** [count]: of the list's last save, as a release names it ([ReleaseLog]). [files]: the blocks of an unpacked file's area. */
    class Listing(val areas: List<LoopArea>, val count: Long, val files: (areaId: String) -> BlockSet? = { null })
}

/** T573a: who the loop asks: the server, or the public host ([public]). */
internal interface LoopSource {
    val public: Boolean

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

    /** Around the gathering of each block. */
    fun <T> during(gather: () -> T): T = gather()

    /** Whether nothing at all can be had from it now: that says nothing of the tile. */
    fun isAway(f: Fetch.Unavailable): Boolean = f.reason.startsWith("server unreachable")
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
 * public host never the state alone. **What deletes:** a recorded release, and a commit that takes an older copy's place; a list
 * that cannot be read stops both and every fetch.
 *
 * [run] takes one area at a time ([Pass]) until none is left that may be asked for; an area is passed once a run, so what fails is
 * tried again at the next wake and not at once. Within a pass a version never chases another: what was fetched since its cause (the tap,
 * the app's opening) is not fetched again, whatever the source announces meanwhile.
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
    /** The datasets the user gave up for a block ("Update from ..."). */
    private val givenUp: (BlockKey) -> Set<String> = { emptySet() },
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

        /** The area list cannot be read. */
        UNREADABLE,

        /** The area is not on the list any more, or may not be asked for. */
        GONE,
    }

    /**
     * A pass's end. [left] blocks are still needed, [heldBack] more failed three times; null: not known. [fetched] tiles came over the
     * network, [failed] tiles did not; [replaced] blocks took an older one's place.
     */
    class Ended(val reason: Reason, val tap: Asks.Tap?, val left: Int?, val heldBack: Int, val fetched: Int, val failed: Int, val replaced: Int, val looseLeft: Boolean, val why: String?) {
        /** Nothing is needed any more: the area lies in blocks. */
        val whole: Boolean get() = left == 0 && heldBack == 0

        /** Every block was looked at: what is missing now was asked for and did not come. */
        val looked: Boolean get() = reason == Reason.DONE && left != null
    }

    /**
     * How an area stands by its blocks: how many are [missing], have something [newer] at the source, or are [heldBack] (of the other two). [tiles] are
     * asked for, [tilesHeld] of them held, [tilesDone] of them need nothing of a pass. [speaks]: the row goes by this; else by the record.
     */
    class Standing(val blocks: Int, val missing: Int, val newer: Int, val heldBack: Int, val tiles: Long, val tilesHeld: Long, val tilesDone: Long, val speaks: Boolean)

    // ---- What the areas want ----

    /** The two sets of [BlockPlan], made from one state of the list; [same]: one that differs in nothing they are made from. */
    private class Sets(val listing: LoopAreas.Listing, val top: Int, same: Sets? = null) {
        val areas = listing.areas.associateBy { it.id }
        val wanted: BlockSet = same?.wanted ?: Blocks.wanted(listing.areas.mapNotNull { it.kept }, Blocks.ELEVATION_TOP)
        val asked: BlockSet = same?.asked ?: Blocks.wanted(listing.areas.filter { it.open && it.pinned }.map { it.asked!! }, top)
        private val own: ConcurrentHashMap<String, BlockSet> = same?.own ?: ConcurrentHashMap()

        /** What area [id] may ask for by itself; not what only the wider margin of the depth it holds reaches: that is not kept, nor missing. */
        fun ownAsked(id: String): BlockSet = own.getOrPut(id) {
            val a = areas[id]
            Blocks.wanted(listOfNotNull(a?.asked), top).let { if (a == null || a.asked == a.kept) it else it.intersect(wanted) }
        }

        /** What area [id] keeps; null when it is not on the list. */
        fun ownKept(id: String): BlockSet? = areas[id]?.let { a -> listing.files(id) ?: Blocks.wanted(listOfNotNull(a.kept), Blocks.ELEVATION_TOP) }
    }

    private var made: Pair<List<Any?>, Sets>? = null

    /** The sets of the list as it is now; null while it cannot be read. Made anew only when something they are made from differs. */
    private fun sets(): Sets? = synchronized(areas.lock) { areas.list() }?.let { l ->
        val top = if (source()?.public == false) Blocks.ELEVATION_TOP else Blocks.TRUNK_TOP
        val from = listOf(top) + l.areas.map { listOf(it.id, it.kept, it.asked, it.open && it.pinned) }
        synchronized(this) { Sets(l, top, made?.takeIf { it.first == from }?.second).also { made = from to it } }
    }

    private fun copies(key: BlockKey): List<BlockCopy> = store.copies(key).map { it.copy } + maps(key)

    private fun plan(s: Sets?, offer: (BlockKey) -> SourceOffer?, since: Long? = null) = BlockPlan(
        s?.wanted, s?.listing?.count ?: 0L, now(), ::copies, offer, worse = { k -> offer(k)?.let { ledger.worse(k, it.dataset) } },
        ownWanted = { s?.ownKept(it) }, asked = s?.asked, builtMs = builtMs, sinceMs = since, givenUp = givenUp,
    )

    private fun offersOf(src: LoopSource): Map<BlockLayer, SourceOffer> = BlockLayer.entries.associateWith { l ->
        BlockGather.metaOf(src.copyOf(l)).let { SourceOffer(it.dataset, it.version, if (src.public && l == BlockLayer.MAP) BlockPick.RANK_PUBLIC else null) }
    }

    private fun isHeldBack(key: BlockKey, offer: SourceOffer?) = offer != null && ledger.isHeldBack(key, offer.dataset, offer.version)

    /** The tiles of [key] down to [depth] that the phone does not have of [copy], in a block, kept aside or loose. */
    private fun lacking(copy: String, key: BlockKey, depth: Int): List<Int> {
        val tiles = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(key, depth) { z, x, y -> tiles += Triple(z, x, y) }
        val has = held.hasEach(copy, tiles, key.layer.ext)
        return tiles.filterIndexed { i, _ -> !has[i] }.map { (z, _, _) -> z }
    }

    // ---- From outside ----

    private val coalescer = Coalescer(execute) { run() }

    /** Something changed: a tap, the list, the source, the time. Joined with a wake that has not begun. */
    fun wake(why: String) {
        coalescer.request(why)
    }

    /** The user asks for area [id] ([by]). False: it could not be stored, and nothing happens. */
    fun tap(id: String, by: Asks.By = Asks.By.USER): Boolean {
        try {
            asks.tap(id, by)
        } catch (e: IOException) {
            return false
        }
        sets()?.ownAsked(id)?.let { own -> ledger.clear { own.depth(it) != null } }
        wake("tap")
        return true
    }

    /** The user cancels area [id]: its record says so already, so that no kill brings it back. */
    fun cancel(id: String) {
        pass?.takeIf { it.area.id == id }?.stop(Reason.CANCELLED)
        asks.drop(id)
        wake("cancel")
    }

    /** The system wants it to stop: what is under way ends, a tap stays. */
    fun pause() {
        pass?.stop(Reason.PAUSED)
    }

    /** The app is opened, or a new day begins: a new automatic refresh, each area once. */
    fun opened() {
        synchronized(this) {
            openedMs = now()
            refreshed.clear()
            triedAgain.clear()
        }
        wake("opened")
    }

    private var openedMs = 0L

    /** The areas the automatic refresh passed since [opened], and the held-back blocks it tried once more. */
    private val refreshed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val triedAgain: MutableSet<BlockKey> = ConcurrentHashMap.newKeySet()

    @Volatile private var pass: Pass? = null

    /** The area at work. */
    val at: String? get() = pass?.area?.id

    /** How [id] stands; null where the list cannot be read or there is no such area. */
    fun standing(id: String): Standing? {
        val s = sets() ?: return null
        val a = s.areas[id] ?: return null
        val offers = source()?.let(::offersOf).orEmpty()
        val at = pass?.takeIf { it.area.id == id }
        val plan = at?.planNow(s) ?: plan(s, { offers[it.layer] })
        var blocks = 0
        var missing = 0
        var newer = 0
        var back = 0
        var tiles = 0L
        var has = 0L
        var done = 0L
        for ((key, own) in s.ownAsked(id).walk()) {
            val offer = plan.offer(key)
            val need = plan.need(key) ?: BlockNeed(key, own, plan.state(key, own))
            val n = BlockTiles.whole(key, need.depth).count.toLong()
            blocks++
            tiles += n
            if (need.state != BlockState.MET && isHeldBack(key, offer)) back++
            when (need.state) {
                BlockState.MET -> { has += n; done += n }
                BlockState.STALE, BlockState.BETTER -> { newer++; has += n }
                BlockState.MISSING -> {
                    missing++
                    val there = offer?.let { o -> n - lacking(o.dataset + o.version.name?.let { "@$it" }.orEmpty(), key, need.depth).size } ?: 0L
                    has += there
                    done += there
                }
            }
        }
        return Standing(blocks, missing, newer, back, tiles, has, done, a.done && a.pinned && !a.gated && a.settled)
    }

    // ---- The loop ----

    private val running = ReentrantLock()

    /** One run, on the loop's thread: until nothing is left that may be done now. */
    fun run() {
        running.lock()
        try {
            store.warm() // and what a kill left twice is gone
            val passed = HashSet<String>()
            while (step(passed)) Unit
        } finally {
            running.unlock()
        }
    }

    /** The open releases, then one area. Whether another step may find something. */
    private fun step(passed: MutableSet<String>): Boolean {
        val s = sets() ?: return false
        carried.clear()
        release()
        ledger.retain { s.wanted.depth(it) != null }
        for (t in asks.all) if (t.area !in s.areas) asks.drop(t.area)
        val src = source() ?: return false
        if (!src.ready()) return false
        val (area, tap, auto) = choose(s, src, passed) ?: return false
        passed += area.id
        if (auto) refreshed += area.id
        if (!areas.began(area, tap)) {
            asks.drop(area.id)
            return true
        }
        val p = Pass(area, tap, auto, src)
        pass = p
        val end = try {
            p.run()
        } finally {
            pass = null
        }
        areas.ended(area, end)
        // After the record: killed between the two, the tap finds nothing to fetch and goes at the next start.
        if (end.reason == Reason.DONE && end.left == 0 || end.reason == Reason.CANCELLED) asks.drop(area.id)
        val rests = end.reason in setOf(Reason.PAUSED, Reason.NETWORK, Reason.FULL, Reason.DISK, Reason.UNREADABLE)
        if (rests) refreshed -= area.id // goes on at the next wake
        return !rests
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
                freeNamed(store, e, { sets().let { s -> BlockPlan(s?.wanted, s?.listing?.count ?: 0L, now(), copies = { emptyList() }, offer = { null }, ownWanted = { s?.ownKept(it) }) } }, areas.lock)
            }
        } finally {
            releasing.unlock()
        }
    }

    private data class Choice(val area: LoopArea, val tap: Asks.Tap?, val auto: Boolean)

    /** Whose turn it is: the taps, that of the area under the map's middle first; then what goes on by itself; then the automatic refresh. */
    private fun choose(s: Sets, src: LoopSource, passed: Set<String>): Choice? {
        fun may(a: LoopArea?) = a != null && a.open && a.id !in passed
        val under = focus()
        val taps = asks.all.filter { t -> may(s.areas[t.area]) && (!src.public || asks.left(t.area, HOST)) }
        (taps.firstOrNull { it.area in under } ?: taps.firstOrNull())?.let { return Choice(s.areas.getValue(it.area), it, false) }
        if (src.public) return unsettled(s, src, passed)
        s.listing.areas.filter { may(it) && !it.done && it.resumes && it.pinned }.minWithOrNull(compareBy({ it.want.createdAt }, { it.id }))?.let { return Choice(it, null, false) }
        val allowance = day.allowance()
        if (!allowance.automatic) return unsettled(s, src, passed)
        val own = s.listing.areas.filter { may(it) && it.done && it.pinned && !it.cancelled && it.refreshes && it.id !in refreshed }
        if (own.isEmpty()) return unsettled(s, src, passed)
        val offers = offersOf(src)
        val plan = BlockRefreshPlan.plan(
            BlockRefreshInput(
                own.map { it.want }, { s.ownAsked(it.id) }, plan(s, { offers[it.layer] }),
                checkedMs = { k -> offers[k.layer]?.let { ledger.of(k, it.dataset).lookedAtMs } ?: 0L }, heldBack = { isHeldBack(it, offers[it.layer]) },
                bytes = { n -> bytesOf(n, src) }, focus = under, trips = trips(), trigger = RefreshTrigger.Open, mode = RefreshMode.SERVER, allowance = allowance,
                nowMs = now(), versionSeenMs = versionSeenMs(), heldBackTried = triedAgain,
            ),
        )
        val full = day.reached()
        return plan.automatic.firstOrNull { !full || it.bytes == 0L }?.let { Choice(s.areas.getValue(it.wantId), null, true) } ?: unsettled(s, src, passed)
    }

    /** A finished area that needs nothing any more and was not told so: a kill came just before. Its pass asks for nothing. */
    private fun unsettled(s: Sets, src: LoopSource, passed: Set<String>): Choice? {
        val offers = offersOf(src)
        return s.listing.areas.firstOrNull { a ->
            a.open && a.done && a.pinned && !a.settled && a.id !in passed && plan(s, { offers[it.layer] }).let { p -> s.ownAsked(a.id).walk().all { (k, _) -> p.need(k)?.state == BlockState.MET } }
        }?.let { Choice(it, null, false) }
    }

    /** What [n] costs of the network: nothing for a tile that the phone has, loose or kept aside. */
    private fun bytesOf(n: BlockNeed, src: LoopSource): Long {
        val copy = src.copyOf(n.key.layer)
        return if (n.state == BlockState.STALE && '@' !in copy) BlockRefreshPlan.estimate(n) else lacking(copy, n.key, n.depth).sumOf { AreaManifest.estimate(n.key.layer.route, it) }
    }

    /**
     * How often a block was gathered in a pass and how often that [failed]; [at]: how many answers had come at the first failure; [counts]: it
     * failed for itself, and not because nothing could be had.
     */
    private class Tries(var gathered: Int = 0, var failed: Int = 0, var at: Int = 0, var counts: Boolean = false)

    /**
     * The blocks of one area, from one source, for one cause: [tap], an unfinished area that goes on, or [auto]matically. What the source
     * announces is taken once, at the beginning; a block is judged again just before it is asked for, and after it came.
     */
    private inner class Pass(val area: LoopArea, val tap: Asks.Tap?, val auto: Boolean, val src: LoopSource) {
        private val offers = offersOf(src)
        private val since = tap?.atMs ?: if (auto && openedMs > 0L) openedMs else now()

        private val stopped = AtomicReference<Reason>()
        @Volatile private var why: String? = null
        @Volatile private var grantSpent = false
        @Volatile private var dayOver = false
        @Volatile private var looseLeft = false
        private val fetched = AtomicInteger()
        private val failedTiles = AtomicInteger()
        private val replaced = AtomicInteger()

        /** The last tile that did not come failed for the source being away. */
        @Volatile private var away = false

        /** Tiles in a row that did not come, and how many answers there were. */
        private val inARow = AtomicInteger()
        private val answers = AtomicInteger()

        private val tries = ConcurrentHashMap<BlockKey, Tries>()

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
            var rounds = 0
            while (stopped.get() == null && rounds++ < ROUNDS) {
                val todo = needs().orEmpty().filter { (n, back) -> !back || auto && triedAgain.add(n.key) }.map { it.first }.filter { mayTry(it.key) }
                if (todo.isEmpty()) break
                through(todo)
                if (grantSpent || dayOver) break
            }
            if (!area.settled && stopped.get() == null) tidy()
            gather.awaitClosed()
            val rest = needs()
            for ((n, _) in rest.orEmpty()) tries[n.key]?.let { t ->
                // Losing the network holds nothing back: only a block that failed for itself, or while others came.
                if (t.failed > 0 && (t.counts || answers.get() > t.at)) offers[n.key.layer]?.let { ledger.failed(n.key, it.dataset, it.version) }
            }
            val back = rest.orEmpty().count { (n, _) -> isHeldBack(n.key, offers[n.key.layer]) }
            val reason = stopped.get() ?: if (grantSpent) Reason.GRANT else if (dayOver) Reason.DAY else Reason.DONE
            return Ended(reason, tap, rest?.let { it.size - back }, back, fetched.get(), failedTiles.get(), replaced.get(), looseLeft, why)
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
            when {
                s == null -> stop(Reason.UNREADABLE)
                s.areas[area.id]?.open != true -> stop(Reason.GONE)
                tap != null && asks.of(area.id) == null -> stop(Reason.CANCELLED)
                else -> return s
            }
            return null
        }

        /** What this area needs now, in the order it is asked for, each with whether it is held back; null: not known. */
        private fun needs(): List<Pair<BlockNeed, Boolean>>? {
            val s = goesOn() ?: return null
            val plan = planNow(s)
            val own = s.ownAsked(area.id)
            val all = own.walk().mapNotNull { (k, _) -> plan.need(k) }.filter { it.state != BlockState.MET }.toList()
            return all.sortedWith(order(own, plan)).map { it to isHeldBack(it.key, offers[it.key.layer]) }
        }

        /**
         * The trunk first, so that the whole area is there coarsely; what is missing before what is only older; from the square under
         * the map's middle outwards, a map block and then the elevation under it. What is older: the longest unchecked first.
         */
        private fun order(own: BlockSet, plan: BlockPlan): Comparator<BlockNeed> {
            fun square(k: BlockKey) = (k.z - BlockLayer.MAP.root).coerceAtLeast(0).let { k.x shr it to (k.y shr it) }
            val middle = view()?.takeIf { (x, y) -> own.has(BlockKey(BlockLayer.MAP, BlockLayer.MAP.root, x, y), BlockLayer.MAP.root) } ?: run {
                val roots = own.walk().filter { !it.first.isTrunk }.map { square(it.first) }.toList()
                if (roots.isEmpty()) 0 to 0 else (roots.minOf { it.first } + roots.maxOf { it.first }) / 2 to (roots.minOf { it.second } + roots.maxOf { it.second }) / 2
            }
            val seen = HashMap<BlockKey, Long>()
            fun checked(k: BlockKey) = seen.getOrPut(k) { maxOf(plan.copies(k).maxOfOrNull { it.fetchedAtMs } ?: 0L, offers[k.layer]?.let { ledger.of(k, it.dataset).lookedAtMs } ?: 0L) }
            fun far(k: BlockKey) = square(k).let { (x, y) -> (x - middle.first).toLong().let { it * it } + (y - middle.second).toLong().let { it * it } }
            return compareBy<BlockNeed>(
                { it.state == BlockState.STALE }, { !it.key.isTrunk }, { if (it.key.isTrunk) it.key.z else 0 }, { if (it.state == BlockState.STALE) checked(it.key) else 0L },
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
            if (releases.open.any { it.name !in carried }) release()
            val s = goesOn() ?: return
            val need = planNow(s).need(key)?.takeIf { it.state != BlockState.MET } ?: return // met meanwhile, or let go
            val offer = offers.getValue(key.layer)
            val anew = need.state == BlockState.STALE && offer.version.name == null
            val lacks = anew || lacking(src.copyOf(key.layer), key, need.depth).isNotEmpty()
            if (lacks && tap == null && auto && day.reached()) { dayOver = true; return }
            if (lacks && bounded(key.layer) && !asks.left(area.id, HOST)) { grantSpent = true; return }
            val want = BlockWant(key, BlockTiles.whole(key, need.depth))
            val aside = ArrayList<String>()
            if (need.state == BlockState.MISSING && lacks) for (p in src.peers) {
                val e = src.during { gather.gather(want, p) }
                if (ended(key, e, offer, ofPeer = true)) return
                if (planNow(sets()).need(key)?.state == BlockState.MET) return
                if (e.state == BlockGather.State.STAGED) e.held?.let { aside += it.id }
            }
            val had = store.files(key).any { !it.staged }
            val e = src.during { gather.gather(want, since = if (anew) maxOf(1L, since) else 0L) }
            if (e.state == BlockGather.State.COMMITTED) {
                if (had) replaced.incrementAndGet()
                if (aside.isNotEmpty()) store.delete(aside) // what a phone gave of it is there twice
            }
            ended(key, e, offer, ofPeer = false)
        }

        /** Writes down what became of [key]; true where the pass is over. */
        private fun ended(key: BlockKey, e: BlockGather.End, offer: SourceOffer, ofPeer: Boolean): Boolean {
            fetched.addAndGet(e.fetched)
            if (e.looseLeft) looseLeft = true
            val t = tries.getOrPut(key) { Tries() }
            if (!ofPeer) t.gathered++
            when (e.state) {
                BlockGather.State.COMMITTED -> ledger.committed(key, offer.dataset)
                BlockGather.State.DROPPED -> e.note?.let { ledger.refused(key, it) }
                BlockGather.State.STAGED -> if (e.failed > 0 && !ofPeer) {
                    if (t.failed++ == 0) t.at = answers.get()
                    t.counts = !away
                }
                BlockGather.State.FULL -> stop(Reason.FULL)
                BlockGather.State.FAILED -> {
                    t.failed++
                    t.counts = true
                    stop(Reason.DISK, e.why)
                }
                BlockGather.State.HELD, BlockGather.State.STOPPED -> Unit
            }
            // Looked at as often as a pass may and still not met, though no tile failed: held back like one that fails.
            if (!mayTry(key) && t.failed == 0 && stopped.get() == null) {
                t.failed++
                t.counts = true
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

        /** The answer for [t], or null where it may not be asked for: the pass is stopped, or the grant does not cover it. */
        private fun ask(t: BlockGather.Tile): Fetch? {
            if (stopped.get() != null) return null
            val layer = t.key.layer
            if (bounded(layer) && !asks.take(area.id, HOST)) {
                grantSpent = true
                return null
            }
            val f = try {
                asTile(layer, src.get(t))
            } catch (e: Exception) {
                Fetch.Unavailable(e.message ?: e.javaClass.simpleName)
            }
            if (f is Fetch.Hit && !f.cached) {
                val n = f.bytes.size.toLong()
                if (bounded(layer)) asks.got(area.id, HOST, n) else if (tap != null) asks.counted(area.id, if (src.public) ELEVATION_HOST else SERVER, n)
                if (auto) day.count(n)
            }
            if (f is Fetch.Unavailable) {
                away = src.isAway(f)
                val all = failedTiles.incrementAndGet()
                if (inARow.incrementAndGet() >= STALL_TILES) stop(Reason.NETWORK, f.reason) else if (all >= MAX_FAILED_TILES) stop(Reason.FAILING, f.reason)
            } else {
                inARow.set(0)
                answers.incrementAndGet()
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
    }
}
