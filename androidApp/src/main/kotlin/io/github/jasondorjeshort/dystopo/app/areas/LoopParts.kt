package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.isTile
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import java.util.concurrent.locks.ReentrantLock

/**
 * T573a: what the loop waits for before it asks its source for an area, in this order: the routes of the area that came just before are
 * built ([building]); the app may use the network now ([mayAsk]: it is on screen, or the system gave its job one); the tiles on the phone
 * are counted ([counted]), without which it would fetch what is there; and the source has said what it serves ([known]), without which
 * everything held would look older. Who ends a wait wakes the loop: the build, the job or the opening, the count; for the versions
 * [later] is asked for another wake.
 *
 * The source is asked what it serves ([ask]) for the first area of a run and once a [RETRY_MS] after that, and after a tap at once
 * ([tapped]), whatever it answered a moment ago.
 */
internal class LoopGate(
    private val building: () -> Boolean,
    private val mayAsk: () -> Boolean,
    private val counted: () -> Boolean,
    private val known: () -> Boolean,
    private val ask: () -> Unit,
    private val later: (delayMs: Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Wait { BUILD, NETWORK, COUNT, VERSIONS }

    /** What it waited for when it was asked last; null: nothing. */
    @Volatile var waitsFor: Wait? = null
        private set

    private var askedAt = 0L
    @Volatile private var anew = true

    /** The user asked for something: the next [ready] tries the source, though it was away a moment ago. */
    fun tapped() { anew = true }

    fun ready(): Boolean {
        val w = when {
            building() -> Wait.BUILD
            !mayAsk() -> Wait.NETWORK
            !counted() -> Wait.COUNT
            !answered() -> Wait.VERSIONS
            else -> null
        }
        waitsFor = w
        if (w == Wait.VERSIONS) later(RETRY_MS)
        return w == null
    }

    private fun answered(): Boolean {
        val at = now()
        if (anew || at - askedAt !in 0 until RETRY_MS) {
            anew = false
            askedAt = at
            ask()
        }
        return known()
    }

    companion object {
        const val RETRY_MS = 60_000L
    }
}

/** T573a: whether [fetcher]'s first source has said what it serves: its versions, that it has none (an older server), or it is the phone's own reader. */
internal fun versionsKnown(fetcher: OnlineFetcher): Boolean = fetcher.sourceList.first().let { s ->
    fetcher.server == DirectSources.SERVER || s.versionsSupported == false || fetcher.currentVersions()[s.key].orEmpty().values.any { it.isNotEmpty() }
}

/**
 * T573a: the phone's online source as the loop asks it. A tile is asked of the first source and nowhere else; the phones nearby are asked by
 * the block ([peers]). [ready] is the loop's gate; [drop] takes a cached answer that is no tile out of the cache, by route and path;
 * [coarse] does so with an elevation tile that a map view kept as a copy of a shallower one, and says so (T398); [around] is put round each
 * block; [told] hears every answer.
 */
internal class OnlineSource(
    private val fetcher: OnlineFetcher,
    private val ready: () -> Boolean,
    private val drop: (route: String, path: String) -> Unit,
    private val coarse: (route: String, path: String, got: Fetch) -> Boolean = { _, _, _ -> false },
    private val deepest: Int = BlockLayer.ELEVATION.deepest,
    private val around: ((() -> Unit) -> Unit) = { it() },
    private val told: (BlockGather.Tile, Fetch) -> Unit = { _, _ -> },
) : LoopSource {
    private val own = fetcher.sourceList.first()
    override val nearby: Boolean get() = own.peer
    override val public: Boolean get() = fetcher.server == DirectSources.SERVER

    override fun copyOf(layer: BlockLayer): String = own.prefix(layer.route)
    override fun ready(): Boolean = ready.invoke()
    override fun get(t: BlockGather.Tile): Fetch = from(own, t).let { if (nearby) ofPhone(it) else it }.also { if (it !is Fetch.Unavailable || it.asked) told(t, it) } // T628: what nobody was asked for did not fail

    /** T586: what a phone nearby does not have may well exist: only a map source can say that there is none. */
    private fun ofPhone(got: Fetch): Fetch = if (got is Fetch.Missing) Fetch.Unavailable("not on that phone") else got
    override val elevationDeepest: Int get() = deepest

    override fun takes(t: BlockGather.Tile, tile: BlockTile): Boolean =
        !public || t.key.layer != BlockLayer.ELEVATION || tile.bytes?.let { DirectSources.coarserThanDownload(t.z, it, deepest) } != true

    /** A phone that does not answer is not asked again for that block. */
    override val peers: List<BlockGather.From> get() = fetcher.sourceList.filter { it.peer && it !== own }.map { s ->
        BlockGather.From({ s.prefix(it.route) }) { tiles, answer ->
            for (t in tiles) {
                val got = from(s, t)
                if (got is Fetch.Hit) told(t, got) // what it does not have is no failure
                if (!answer(t, ofPhone(got)) || got !is Fetch.Hit) break
            }
        }
    }

    override fun listing(layer: BlockLayer, depth: Int, keys: List<BlockKey>, pause: (Long) -> Boolean): BlockListing? =
        fetcher.askBlocks(own.key, body = BlockListing.ask(layer, depth, keys), pause = pause)?.let { BlockListing.read(layer, depth, keys, it) }

    override fun listing(key: BlockKey, depth: Int, pause: (Long) -> Boolean): TileListing? =
        fetcher.askBlocks(own.key, "/${key.layer.route}/${BlockListing.name(key)}?depth=${BlockListing.depth(key, depth)}", pause = pause)?.let { TileListing.read(key, depth, it) }

    override fun <T> during(gather: () -> T): T {
        var out: Result<T>? = null
        around { out = runCatching(gather) }
        return out!!.getOrThrow()
    }

    private fun from(s: OnlineFetcher.Source, t: BlockGather.Tile): Fetch {
        val route = t.key.layer.route
        fun ask() = DirectSources.download { fetcher.getForBlock(s.key, route, t.path, t.fresh) }
        var got = ask()
        if (coarse(route, t.path, got)) got = ask()
        if (got.let { it is Fetch.Hit && it.cached && !isTile(t.key.layer, it.bytes) }) {
            drop(route, t.path)
            got = ask()
        }
        return got
    }
}

/**
 * T573a (ADR 0089 item 9): what a tap on an area does, before the loop hears of it. In this order, so that a kill between any two leaves
 * something that can stand: it is refused, and nothing has changed but the reason on its row; the record is written, a new one as
 * "pending"; the tap is stored. A new record without its tap goes on by itself on a server, and on the public host waits for another.
 */
internal class LoopTaps(
    private val book: AreaBook,
    private val app: LoopApp,
    private val records: LoopRecords,
    /** Stores the tap and wakes the loop ([Reconciler.tap]). */
    private val tap: (id: String, by: Asks.By, with: String?, update: Boolean?) -> Boolean,
) {
    /**
     * [r] is asked for ([askedRecord]). [counted]: what is on the phone is known, so that the budget can be asked now; else the loop asks it when its turn comes.
     * [with]: it comes with the tap on that area ([Asks.Tap.with]). [there]: it was on the list when [r] was made. T575: an area that was there and is
     * no more, as an edit gave it another id or it was removed, does not come back by the tap. T576: [made] makes the record from the list as it is when
     * it is put there, under the list's lock: one that another tap or a trip put there meanwhile is asked for as it is, and not written over as new.
     * T625: [update]: whether the tap renews what is only old by age ([Reconciler.tap]); a new area's never does.
     * Answers the record that is on the list.
     * @throws AreaDownload.BudgetRefused it does not fit
     * @throws AreaDownload.CapRefused more map tiles than the public source allows, of what is not fetched in part
     * @throws IllegalStateException the phone could not write it down
     */
    fun start(r: Areas.Record, by: Asks.By = Asks.By.USER, counted: Boolean = true, with: String? = null, there: Boolean = false, update: Boolean? = null, made: (List<Areas.Record>) -> Areas.Record = { r }): Areas.Record {
        val old = synchronized(book.lock) { (book.records() ?: error(UNREADABLE)).firstOrNull { it.id == r.id } }
        val was = there || old != null
        fun isThere() = book.records().orEmpty().any { it.id == r.id }
        check(old != null || !was) { CHANGED }
        val renews = if (was) update else false
        if (counted) {
            capOf(r, renews)?.let { why ->
                if (old != null) refused(old, why, AutoResume.STOP_CAP)
                throw AreaDownload.CapRefused(why)
            }
            records.refusal(r, app.cost(r, renews))?.let { why ->
                if (old != null) refused(old, why, AutoResume.STOP_REFUSED)
                throw AreaDownload.BudgetRefused(why)
            }
        }
        val (before, put) = synchronized(book.lock) {
            val all = book.records().orEmpty()
            check(!was || isThere()) { CHANGED }
            val new = made(all).tapped()
            book.put(new)
            all.firstOrNull { it.id == new.id } to new
        }
        if (book.saved && tap(put.id, by, with, renews)) return put // not with the list's lock held: the tap takes others
        synchronized(book.lock) { if (before == null) book.remove(put.id) else if (book.records().orEmpty().any { it.id == put.id }) book.put(before) }
        throw IllegalStateException(PHONE_FULL)
    }

    private fun refused(old: Areas.Record, why: String, stop: String) {
        book.update(old.id) { it.copy(error = why, autoResume = (it.autoResume ?: AutoResume()).copy(stopped = stop, budgetMb = app.budgetMb, nextAt = 0L)) }
    }

    /**
     * On the public host an area larger than one tap allows is fetched in part, tap by tap. Not so a trip's corridor, a roads row and
     * added detail: half of one of these is of no use, and it can be asked for smaller.
     */
    private fun capOf(r: Areas.Record, renews: Boolean?): String? = if (!app.public) null else when {
        r.raise != null -> raiseCapRefusalLine(app.cost(r, renews).mapTiles)
        tripsAlone(r, app.want(r)) || RoadsLayer.roadsOnly(r.area) -> capRefusalLine(app.cost(r, renews).mapTiles, lessDetailHelps(r.area))
        else -> null
    }

    companion object {
        const val UNREADABLE = "the list of areas cannot be read"

        /** T575: the area was changed or removed while the download was counted. */
        const val CHANGED = "This area was changed or removed meanwhile, and nothing was started."
    }
}

/**
 * T573c: the record of [all] that an ask for [area] goes to; null: it is new. [of]: the ask is a row's own, of that id: null then
 * says that this row has left the list, and the ask starts nothing (T575, [LoopTaps.CHANGED]). Else the one with the area's
 * id, or one of the same ground and zooms whose id is another: releases to v0.1.60 made some that their areas do not have once read back
 * ([AreaOfInterest.id]). Such a row goes by its own id everywhere, and nobody makes a second one beside it. Pure.
 */
internal fun recordFor(all: List<Areas.Record>, area: AreaOfInterest, of: String? = null): Areas.Record? {
    if (of != null) return all.firstOrNull { it.id == of }
    val id = area.id
    return all.firstOrNull { it.id == id } ?: all.firstOrNull { r ->
        r.pack == null && r.opaque == null && r.area.kind == area.kind && // an id is work: what is cheap to tell first
            listOf(r.area.minZoom, r.area.maxZoom, r.area.demMaxZoom) == listOf(area.minZoom, area.maxZoom, area.demMaxZoom) && r.area.id == id
    }
}

/**
 * T573a: the record of [area] once it is asked for; [old] is the one it has. Only a record made here is [Areas.Record.madeInBlocks] (T576). An area that is there keeps all it holds and stays finished if
 * it is. Added detail that waited begins. The cancel is the loop's to take back ([Reconciler.tap]). Pure.
 */
internal fun askedRecord(old: Areas.Record?, area: AreaOfInterest, name: String, source: String, now: Long, tripId: String? = null, contours: Boolean = false): Areas.Record {
    if (old == null) return Areas.Record(id = area.id, name = name, area = area.withName(name), createdAt = now, source = source, tripId = tripId, contours = contours, madeInBlocks = true)
    val begun = old.raise?.copy(deferred = false)
    return old.copy(
        name = name, area = area.withName(name), tripId = tripId ?: old.tripId, contours = contours || old.contours, raise = begun,
        state = if (begun != null || old.state == "failed") "partial" else old.state,
    )
}

/**
 * T574: whether tiles of [r] may change now by a pass over it; [at]: the area at work ([AreaDownload.at]). A finished area stays "done" while it is
 * updated ([LoopRecords.began]), and an automatic refresh writes nothing into its record, so the state alone does not tell. What answers the map ([io.github.jasondorjeshort.dystopo.app.TileService])
 * and the views ([io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead.AreaMark]) both go by this. Pure.
 */
internal fun changing(r: Areas.Record, at: String?): Boolean = r.pack == null && r.opaque == null && (r.state == "downloading" || r.id == at)

/** T573a: the areas whose tap waits for its turn, the oldest first; [at]: the one at work; [there]: whether an area is on the list. Pure. */
internal fun waitingTaps(taps: List<Asks.Tap>, at: String?, there: (String) -> Boolean): List<String> = taps.map { it.area }.filter { it != at && there(it) }

/** T573a, T619: what an answer of the source to the pass of [j] sets off: the job counts it, the record's size follows, and where the budget is used up the pass is [stop]ped. */
internal fun heard(j: AreaDownload.Job?, t: BlockGather.Tile, got: Fetch, progress: LoopProgress, records: LoopRecords, stop: (id: String) -> Unit) {
    if (j == null) return
    progress.told(j, t, got)
    records.size(j.id)
    if (records.overBudget(j.id)) stop(j.id)
}

/**
 * T573a: fills the [AreaDownload.Job] that the notification, the rows and the trips look at from the pass under way: its tiles and how many
 * of them need nothing more are the area's by its blocks ([AreaStanding]), so an update that finds nearly everything there begins near its
 * end. Counting them takes a while over a large area, so it is done when a tile comes, at most once a second and in a twentieth of the time.
 */
internal class LoopProgress(private val standing: (id: String) -> AreaStanding?, private val now: () -> Long = System::currentTimeMillis) {
    private val counting = ReentrantLock()
    private var countedAt = 0L
    private var took = 0L

    fun begin(r: Areas.Record, source: String, auto: Boolean, trigger: String): AreaDownload.Job {
        val j = AreaDownload.Job(
            r.id, r.name, r.area, source, r.contours, isNew = r.isNew, trigger = trigger, raise = r.raise?.deferred == false, auto = auto, direct = source == DirectSources.SERVER,
        )
        j.stateBefore = if (r.isWhole) "done" else r.state
        count(j, always = true)
        j.state = "tiles"
        return j
    }

    /** The source, or a phone nearby, answered. */
    fun told(j: AreaDownload.Job, t: BlockGather.Tile, f: Fetch) {
        when (f) {
            is Fetch.Hit -> {
                val n = f.bytes.size.toLong()
                if (f.cached) {
                    j.cached.incrementAndGet()
                    j.cachedBytes.addAndGet(n)
                } else {
                    j.fetched.incrementAndGet()
                    j.bytes.addAndGet(n)
                    if (j.auto) j.countedBytes.addAndGet(n)
                    if (j.direct && t.key.layer == BlockLayer.MAP) j.vectorBytes.addAndGet(n)
                }
            }
            Fetch.Missing -> j.missing.incrementAndGet()
            is Fetch.Unavailable -> j.failed.incrementAndGet()
        }
        count(j)
    }

    private fun count(j: AreaDownload.Job, always: Boolean = false) {
        if (!counting.tryLock()) return
        try {
            val at = now()
            if (!always && at - countedAt in 0 until maxOf(EVERY_MS, REST * took)) return
            val s = standing(j.id)
            countedAt = now()
            took = (countedAt - at).coerceAtLeast(0L)
            if (s == null) return
            j.planned.set(s.tiles.toInt())
            j.done.set(s.tilesDone.toInt())
            j.standing = s
        } finally {
            counting.unlock()
        }
    }

    /** The pass is over, and [r] is written; null: the area went. T583a: it is over too where the count throws. */
    fun end(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) {
        try { count(j, always = true) } finally { over(j, r, end) }
    }

    private fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended) {
        j.finishedAt = now()
        j.error = r?.error
        if (end.reason == Reconciler.Reason.PAUSED) j.pausedBy = RESUME_PAUSED
        if (end.reason == Reconciler.Reason.NETWORK) { j.stalled = end.why ?: RESUME_STALLED; j.stalledByNetwork = true }
        if (end.reason == Reconciler.Reason.FULL) j.full = true
        if (end.reason == Reconciler.Reason.GRANT) j.capStopped = true
        if (end.reason == Reconciler.Reason.DAY) j.limitStopped = true
        j.cancelled = end.reason == Reconciler.Reason.CANCELLED
        j.state = when {
            r == null || end.reason == Reconciler.Reason.GONE || end.reason == Reconciler.Reason.CANCELLED -> "cancelled"
            end.finished -> "done"
            else -> "partial"
        }
    }

    private companion object {
        const val EVERY_MS = 1000L
        const val REST = 20L
    }
}
