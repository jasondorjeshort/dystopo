package io.github.jasondorjeshort.dystopo.areas

/** T443i: where tiles come from, as the ranker sees it (ADR 0060, ADR 0074). */
enum class RefreshMode(val key: String) {
    /** A server of the user's own: automatic work allowed. */
    SERVER("server"),

    /** The public vector source directly: taps only, one ADR 0074 part a tap. */
    DIRECT("direct"),

    /** The public instance of the server (ADR 0052): taps only, no parts (a server has its own limits). */
    PUBLIC("public");

    /** Automatic work (class 1) is allowed from this source. */
    val automatic: Boolean get() = this == SERVER
}

/** T443i: what started the planning run. */
sealed class RefreshTrigger(val key: String) {
    /** The user tapped Download or Update on [wantId] at [atMs]: a class 0 entry in tap order. */
    data class Tap(val wantId: String, val atMs: Long) : RefreshTrigger("tap")

    /** The app's opening (`ResumeCheck`'s `start`). */
    data object Open : RefreshTrigger("open")

    /** The daily WorkManager check (ADR 0060's amendment of 2026-12-03). */
    data object Daily : RefreshTrigger("daily")

    /** A resume of interrupted work (a foreground return, a worker restarted): not a new automatic run. */
    data object Resume : RefreshTrigger("resume")

    /** A new automatic run: the runs in which a held-back cell is retried once ([RefreshPlan]). */
    val newAutomaticRun: Boolean get() = this == Open || this == Daily
}

/**
 * T443i: the day's allowance for automatic work (ADR 0060's refresh settings; the counter is T443d's). [automatic] is "Keep
 * offline maps up to date: Automatically"; [limitBytes] the "Background updates up to" amount (null: Unlimited);
 * [usedTodayBytes] what automatic work has already received on [localDay] (the local calendar day as an epoch day). A tap
 * never counts.
 */
data class RefreshAllowance(val automatic: Boolean = true, val limitBytes: Long? = null, val usedTodayBytes: Long = 0L, val localDay: Long = 0L) {
    init {
        require(limitBytes == null || limitBytes > 0) { "limit $limitBytes" }
        require(usedTodayBytes >= 0) { "used $usedTodayBytes" }
    }
}

/**
 * T443i: a newer pack offered for [pack] (a catalog pack held, or the pack behind a want): its resumable update of
 * [totalBytes], [doneBytes] of it already received (the `.part` file), offered since [offeredAtMs] (0: not known).
 */
data class PackUpdate(val pack: String, val totalBytes: Long, val doneBytes: Long = 0L, val offeredAtMs: Long = 0L) {
    val remainingBytes: Long get() = (totalBytes - doneBytes).coerceAtLeast(0L)
}

/** T443i: a want's ADR 0074 parts in direct mode and the part its next tap starts ([next], 0-based; [AreaParts.count]: all held). */
data class DirectParts(val parts: AreaParts, val next: Int)

/**
 * T443i: everything the ranker reads, pure. [wants] and [union] give each want's cells and the store's wanted set (packs'
 * coverage subtracted, [WantUnion.wanted]); [ledger] and [held] the cells' facts and tiles; [freshness] the versions each
 * route must carry (the plan sets its clock to [nowMs] and S1's age rule on: [CellFreshness] is the one staleness rule);
 * [focus] the want ids under the view's centre and crossed by a navigated route; [trips] each trip id's start; [taps] the
 * tapped downloads and Updates not yet finished, any order (the [trigger], when a tap, is added); [mode], [allowance];
 * [packUpdates] the newer packs offered; [parts] each want's ADR 0074 parts (direct mode; a want without an entry is one
 * part); [versionSeenMs] when each route's current version was first seen (the 14-day promotion's start; a route without
 * one counts from the cell's fetched-at); [heldBackTried] the held-back cells already retried in this automatic run.
 */
class RefreshInput(
    val wants: List<Want>,
    val union: WantUnion,
    val ledger: CellLedgerView = CellLedgerView.EMPTY,
    val held: HeldTiles = HeldTiles.NONE,
    val freshness: CellFreshness = CellFreshness(),
    val focus: Set<String> = emptySet(),
    val trips: Map<String, Long> = emptyMap(),
    val taps: List<RefreshTrigger.Tap> = emptyList(),
    val trigger: RefreshTrigger = RefreshTrigger.Open,
    val mode: RefreshMode = RefreshMode.SERVER,
    val allowance: RefreshAllowance = RefreshAllowance(),
    val nowMs: Long = 0L,
    val packUpdates: List<PackUpdate> = emptyList(),
    val parts: Map<String, DirectParts> = emptyMap(),
    val versionSeenMs: Map<String, Long> = emptyMap(),
    val heldBackTried: Set<CellKey> = emptySet(),
)

/**
 * T443i: one step of the plan: a cell ([cell], its [state] before the step) or a pack's update ([pack]), planned under
 * [wantIds] (a cell: the want it is planned under, the first in the order that holds it; a pack: every want behind it), in
 * class [klass] (0 tapped, 1 automatic) and [tier] (1 to 3; 0 in class 0), its estimated [bytes] (a cell: its missing tiles
 * by [AreaManifest.estimate]; a pack: what is left of its update), and the [days] it runs on with the bytes of each (day 0 is
 * the allowance's local day; a cell runs on one day, a pack may span several). [counted]: against the day's allowance (class 1).
 * [part]: the ADR 0074 part a direct-mode tap starts (null otherwise).
 */
class RefreshStep(
    val klass: Int,
    val tier: Int,
    val wantIds: List<String>,
    val cell: CellMask?,
    val state: CellState?,
    val pack: String?,
    val bytes: Long,
    val days: List<Pair<Int, Long>>,
    val part: Int? = null,
) {
    val counted: Boolean get() = klass == 1
    val firstDay: Int get() = days.firstOrNull()?.first ?: 0
    val lastDay: Int get() = days.lastOrNull()?.first ?: 0

    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "class" to klass, "tier" to tier, "wants" to wantIds,
        "cell" to cell?.key?.toString(), "tiles" to cell?.tiles, "state" to state?.key, "pack" to pack, "part" to part?.let { it + 1 },
        "bytes" to bytes, "counted" to counted, "days" to days.map { (d, b) -> linkedMapOf("day" to d, "bytes" to b) },
    ).filterValues { it != null }
}

/**
 * T443i (ADR 0060's order as amended 2026-12-05; the owner: "an algorithm to prioritize which part of the download to do first
 * ... downloads slowly keep up over time"): the store-wide download ranker, pure and unused until T443d. One queue over the
 * union of every want's cells, first downloads and refreshes alike ([plan]).
 *
 * **Class 0, tapped.** The tapped downloads and Updates not yet finished, and their resumes, in tap order: each its want's
 * absent and stale cells ([CellProgress]'s rule) in [Cells.ORDER], never counted, all on day 0. In direct mode one ADR 0074
 * part a tap ([DirectParts]: the k-th pending tap of a want starts its part `next + k`); from the public instance and a
 * server the whole want. A tapped want with a pack behind it and a newer pack offered is its pack's update.
 *
 * **Class 1, automatic.** Only from a server ([RefreshMode.automatic]) with "Automatically" on ([RefreshAllowance.automatic]);
 * otherwise [refused] says why and nothing is planned. By tier: [TIER_FOCUS] the wants in [RefreshInput.focus] and those a
 * navigation asks; [TIER_TRIPS] trip corridors (a trip with a start, the sooner first, then those without: saved routes) and a
 * want stale over [PROMOTE_AFTER_MS] (14 days, a design figure); [TIER_REST] the rest. A cell several wants share is planned
 * once, under the first want in the order that holds it (so at its best tier), with every want's tiles of it. Within a tier
 * (after T2's trip start) a want already part-done finishes first (some cells present, some to fetch: a refresh or a first
 * download cut off), then the want with the oldest cell to fetch first (an absent cell is the oldest, fetched-at 0; a stale
 * one by when it was last made whole), then by creation and id; within a want [Cells.ORDER] (shallow first, `dem` before
 * `osm`). A held-back cell is walked once in a new automatic run ([RefreshTrigger.newAutomaticRun]) unless already in
 * [RefreshInput.heldBackTried] (ADR 0060's Failures, the amendment's design figure).
 *
 * **A pack is a step** (the owner, "have packs auto update"): the wants with a pack behind it whose newer pack is offered
 * ([PackUpdate]) are one step, the update, at their best tier, sorted with the wants (part-done when [PackUpdate.doneBytes] is
 * above 0, old by [PackUpdate.offeredAtMs]); its bytes are what is left of the update, resumable across days.
 *
 * **A day at a time** (the owner): class 1 runs to the limit less today's use and stops after the cell in flight (a cell is
 * never split: the last cell of a day may pass the limit); a pack's update stops at the limit mid-file and resumes the next
 * day (its transfer is resumable, T443k). Each later local day takes the whole limit. [daysLeft] is the days class 1 needs,
 * today counted (1: done today; 0: nothing to do); a tap never counts.
 *
 * Not done here (proposal 0081's suggestion): grouping a search shard's cells within one priority class, so a shard's cells
 * move on the same day; the within-want [Cells.ORDER] is unchanged.
 */
class RefreshPlan(
    val steps: List<RefreshStep>,
    val localDay: Long,
    val daysLeft: Int,
    val refused: String?,
    val trigger: RefreshTrigger,
    val mode: RefreshMode,
) {
    /** The class 0 steps (tapped, uncounted). */
    val tapped: List<RefreshStep> get() = steps.filter { it.klass == 0 }

    /** The class 1 steps (automatic, counted). */
    val automatic: List<RefreshStep> get() = steps.filter { it.klass == 1 }

    /** The steps that run on day 0: every class 0 step and the class 1 steps the allowance lets through today. */
    fun today(): List<RefreshStep> = steps.filter { it.firstDay == 0 }

    /** The bytes of class 1 planned on [day]. */
    fun countedBytes(day: Int): Long = automatic.sumOf { s -> s.days.filter { it.first == day }.sumOf { it.second } }

    /** The local day class 1 finishes on; null when it has nothing to do. */
    val finishDay: Long? get() = if (daysLeft == 0) null else localDay + daysLeft - 1

    private val rank: Map<CellKey, Int> by lazy {
        val m = HashMap<CellKey, Int>()
        for ((i, s) in steps.withIndex()) s.cell?.let { m.getOrPut(it.key) { i } }
        m
    }

    /**
     * The plan's order over cell keys, for [CellProgress.next] (T443b's writer): a planned cell by its first step, a key not
     * planned after every planned one; ties (keys not planned) by [Cells.ORDER]. A total order, as [CellProgress.next] needs.
     * The same instance on every call: [CellProgress] keeps its sort for the comparator it was last given.
     */
    fun order(): Comparator<CellKey> = order

    private val order: Comparator<CellKey> by lazy {
        Comparator { a, b ->
            val ra = rank[a] ?: Int.MAX_VALUE
            val rb = rank[b] ?: Int.MAX_VALUE
            if (ra != rb) ra.compareTo(rb) else Cells.ORDER.compare(a, b)
        }
    }

    /** The cells planned, class [klass] only when given. */
    fun cells(klass: Int? = null): CellSet {
        val b = CellSet.Builder()
        for (s in steps) if (klass == null || s.klass == klass) s.cell?.let { b.add(it) }
        return b.build()
    }

    /** For the devtool and a debug route: the counts, the bytes by class, tier and day, and the first [maxSteps] steps. */
    fun json(maxSteps: Int = 50): Map<String, Any?> {
        val a = automatic
        return linkedMapOf(
            "trigger" to trigger.key, "mode" to mode.key, "refused" to refused,
            "steps" to steps.size, "cells" to steps.count { it.cell != null }, "packs" to steps.count { it.pack != null },
            "tapped" to linkedMapOf("steps" to tapped.size, "bytes" to tapped.sumOf { it.bytes }),
            "automatic" to linkedMapOf(
                "steps" to a.size, "bytes" to a.sumOf { it.bytes },
                "byTier" to (1..3).associate { t -> "T$t" to a.filter { it.tier == t }.let { linkedMapOf("steps" to it.size, "bytes" to it.sumOf { s -> s.bytes }) } },
                "heldBackRetried" to a.count { it.state == CellState.HELD_BACK },
            ),
            "todayCountedBytes" to countedBytes(0), "daysLeft" to daysLeft, "localDay" to localDay, "finishDay" to finishDay,
            "byDay" to (0 until daysLeft).map { d -> countedBytes(d) },
            "first" to steps.take(maxSteps).map { it.json() },
        )
    }

    companion object {
        /** Class 1's first tier: the wants in focus (the view's centre, a navigated route). */
        const val TIER_FOCUS = 1

        /** Class 1's second tier: trips (the sooner first), saved routes, and a want stale over [PROMOTE_AFTER_MS]. */
        const val TIER_TRIPS = 2

        /** Class 1's third tier: the rest. */
        const val TIER_REST = 3

        /** A want stale this long moves up to [TIER_TRIPS] (the coordinator's design figure, ADR 0060's amendment of 2026-12-05). */
        const val PROMOTE_AFTER_MS = 14L * 24 * 3600 * 1000

        /** Why class 1 is not planned: a mode that refuses it, or "Only when I tap Update". */
        const val REFUSED_DIRECT = "direct"
        const val REFUSED_PUBLIC = "public"
        const val REFUSED_OFF = "off"

        /** The plan of [input] (see the class comment). */
        fun plan(input: RefreshInput): RefreshPlan = Planner(input).run()
    }
}

/** T443i: one planning run ([RefreshPlan.plan]). */
private class Planner(val input: RefreshInput) {
    private val freshness = input.freshness.copy(nowMs = input.nowMs, byAge = true)
    private val byId = input.wants.associateBy { it.id }
    private val wanted = input.union.wanted(input.wants)
    private val ownCells = HashMap<String, CellSet>()
    private val packs = input.packUpdates.associateBy { it.pack }

    /** [w]'s cells the store wants: its own less what the packs cover ([WantUnion.wanted]). */
    private fun cellsOf(w: Want): CellSet = ownCells.getOrPut(w.id) { WantUnion.intersect(input.union.cellsOf(w), wanted) }

    private fun bytes(key: CellKey, tiles: Int): Long =
        tiles * AreaManifest.estimate(if (key.route == input.union.viewRoute) AreaManifest.ROUTE_OSM else key.route, key.z)

    private fun toFetch(s: CellStatus, retry: Boolean): Boolean = when (s.state) {
        CellState.ABSENT, CellState.STALE -> true
        CellState.HELD_BACK -> retry && s.key !in input.heldBackTried
        CellState.PRESENT -> false
    }

    fun run(): RefreshPlan {
        val steps = ArrayList<RefreshStep>()
        val tappedBits = CellSet.Builder()
        val tappedPacks = HashSet<String>()
        planTaps(steps, tappedBits, tappedPacks)
        val refused = when {
            input.mode == RefreshMode.DIRECT -> RefreshPlan.REFUSED_DIRECT
            input.mode == RefreshMode.PUBLIC -> RefreshPlan.REFUSED_PUBLIC
            !input.allowance.automatic -> RefreshPlan.REFUSED_OFF
            else -> null
        }
        val auto = if (refused == null) planAutomatic(Cells.minus(wanted, tappedBits.build()), tappedPacks) else emptyList()
        val (dated, days) = byDay(auto)
        steps += dated
        return RefreshPlan(steps, input.allowance.localDay, days, refused, input.trigger, input.mode)
    }

    /** Class 0: the pending taps in tap order, each its want's cells to fetch (one part a tap in direct mode), or its pack's update. */
    private fun planTaps(steps: MutableList<RefreshStep>, bits: CellSet.Builder, tappedPacks: MutableSet<String>) {
        val taps = (input.taps + listOfNotNull(input.trigger as? RefreshTrigger.Tap)).distinct().sortedBy { it.atMs }
        val direct = input.mode == RefreshMode.DIRECT
        val seen = HashMap<String, Int>()
        val planned = HashMap<CellKey, Long>()
        for (tap in taps) {
            val w = byId[tap.wantId] ?: continue
            val k = seen[w.id] ?: 0
            seen[w.id] = k + 1
            if (k > 0 && !direct) continue // a second tap of the same want is the same download
            val update = w.pack?.let { packs[it] }
            if (update != null) {
                if (tappedPacks.add(update.pack) && update.remainingBytes > 0) {
                    steps += RefreshStep(0, 0, wantsOfPack(update.pack), null, null, update.pack, update.remainingBytes, listOf(0 to update.remainingBytes))
                }
                continue
            }
            var cells = cellsOf(w)
            var part: Int? = null
            if (direct) {
                val p = input.parts[w.id]
                if (p != null && p.parts.count > 1) {
                    val idx = p.next + k
                    if (idx >= p.parts.count) continue
                    cells = partCells(cells, p.parts, idx)
                    part = idx
                } else if (k > 0) continue
            }
            val progress = CellProgress(cells, input.held, input.ledger, freshness)
            cells.forEach { c ->
                val before = planned[c.key] ?: 0L
                val rest = c.mask and before.inv()
                if (rest == 0L) return@forEach
                planned[c.key] = before or rest
                bits.add(c.key, rest)
                val s = progress.status(CellMask(c.key, rest))
                if (toFetch(s, retry = false)) {
                    val b = bytes(c.key, s.missingTiles)
                    steps += RefreshStep(0, 0, listOf(w.id), CellMask(c.key, rest), s.state, null, b, listOf(0 to b), part)
                }
            }
        }
    }

    /** The tiles of [cells] in part [k] of [parts] (each tile by [AreaParts.partOf]). */
    private fun partCells(cells: CellSet, parts: AreaParts, k: Int): CellSet {
        val b = CellSet.Builder()
        cells.forEach { c ->
            var m = 0L
            c.forEachTile { x, y -> if (parts.partOf(c.key.z, x, y) == k) m = m or Cells.bit(c.key, x, y) }
            b.add(c.key, m)
        }
        return b.build()
    }

    private fun wantsOfPack(pack: String): List<String> = input.wants.filter { it.pack == pack }.map { it.id }

    /** One want (or one pack's wants) to order in class 1. */
    private class Item(
        val tier: Int, val tripStart: Long, val started: Boolean, val oldest: Long, val createdAt: Long, val id: String,
        val want: Want?, val pack: PackUpdate?, val packWants: List<String> = emptyList(),
    )

    private fun tierOf(w: Want, staleSince: Long?): Int = when {
        w.id in input.focus || w.asks.any { it.reason == AskReason.NAVIGATION } -> RefreshPlan.TIER_FOCUS
        w.asks.any { it.reason == AskReason.TRIP } -> RefreshPlan.TIER_TRIPS
        staleSince != null && input.nowMs - staleSince > RefreshPlan.PROMOTE_AFTER_MS -> RefreshPlan.TIER_TRIPS
        else -> RefreshPlan.TIER_REST
    }

    private fun tripStartOf(w: Want): Long =
        w.asks.mapNotNull { a -> a.tripId?.let { input.trips[it] } }.minOrNull() ?: Long.MAX_VALUE

    /** Class 1 over [cells] (the wanted set less the tapped tiles): the wants and packs ordered, each cell planned once. */
    private fun planAutomatic(cells: CellSet, tappedPacks: Set<String>): List<RefreshStep> {
        val progress = CellProgress(cells, input.held, input.ledger, freshness)
        val status = HashMap<CellKey, CellStatus?>()
        fun statusOf(key: CellKey): CellStatus? = status.getOrPut(key) { progress.status(key) }
        val retry = input.trigger.newAutomaticRun
        val items = ArrayList<Item>()
        for (w in input.wants) {
            if (w.pack != null) continue // planned as its pack's step below, or not at all
            val own = cellsOf(w)
            if (own.isEmpty) continue
            var present = 0
            var fetch = 0
            var oldest = Long.MAX_VALUE
            var staleSince: Long? = null
            own.forEach { c ->
                val s = statusOf(c.key) ?: return@forEach // all its tiles tapped
                when {
                    s.state == CellState.PRESENT -> present++
                    toFetch(s, retry) -> {
                        fetch++
                        val made = input.ledger.records(c.key).maxOfOrNull { if (it.fetchedAtMs > 0) it.fetchedAtMs else 0L } ?: 0L
                        oldest = minOf(oldest, made)
                        if (s.state == CellState.STALE) {
                            val since = staleSince(c.key, s, made)
                            staleSince = minOf(staleSince ?: since, since)
                        }
                    }
                }
            }
            if (fetch == 0) continue
            val tier = tierOf(w, staleSince)
            items += Item(tier, if (tier == RefreshPlan.TIER_TRIPS) tripStartOf(w) else Long.MAX_VALUE, present > 0, oldest, w.createdAt, w.id, w, null)
        }
        for ((pack, update) in packs) {
            if (pack in tappedPacks || update.remainingBytes <= 0) continue
            val ws = input.wants.filter { it.pack == pack && it.flags.keep && !it.flags.off }
            if (ws.isEmpty()) continue
            val since = update.offeredAtMs.takeIf { it > 0 }
            val tier = ws.minOf { tierOf(it, since) }
            val trip = if (tier == RefreshPlan.TIER_TRIPS) ws.minOf { tripStartOf(it) } else Long.MAX_VALUE
            items += Item(tier, trip, update.doneBytes > 0, since ?: 0L, ws.minOf { it.createdAt }, ws.minOf { it.id }, null, update, ws.map { it.id })
        }
        items.sortWith(compareBy<Item>({ it.tier }, { it.tripStart }, { !it.started }, { it.oldest }, { it.createdAt }, { it.id }))
        val out = ArrayList<RefreshStep>()
        val done = HashSet<CellKey>()
        for (item in items) {
            val p = item.pack
            if (p != null) {
                out += RefreshStep(1, item.tier, item.packWants, null, null, p.pack, p.remainingBytes, emptyList())
                continue
            }
            cellsOf(item.want!!).forEach { c ->
                if (!done.add(c.key)) return@forEach
                val s = statusOf(c.key) ?: return@forEach
                if (!toFetch(s, retry)) return@forEach
                // Planned once, at this want's tier, with every want's tiles of the cell (the class 1 set's mask).
                out += RefreshStep(1, item.tier, listOf(item.id), CellMask(c.key, s.wanted), s.state, null, bytes(c.key, s.missingTiles), emptyList())
            }
        }
        return out
    }

    /**
     * Since when a stale cell has been stale: past the age rule, the day it passed it ([CellFreshness.maxAgeMs]); behind its
     * route's version, when that version was first seen ([RefreshInput.versionSeenMs]) or, not known, when the cell was made whole.
     */
    private fun staleSince(key: CellKey, s: CellStatus, made: Long): Long {
        val maxAge = freshness.maxAgeMs(key)
        val rec = s.record
        if (maxAge != null && rec != null && rec.fetchedAtMs > 0) return rec.fetchedAtMs + maxAge
        return maxOf(made, input.versionSeenMs[key.route] ?: made)
    }

    /** Class 1 by local day: the allowance's rest today, the whole limit each later day; a cell whole, a pack split. */
    private fun byDay(steps: List<RefreshStep>): Pair<List<RefreshStep>, Int> {
        if (steps.isEmpty()) return steps to 0
        val limit = input.allowance.limitBytes
        if (limit == null) return steps.map { it.on(listOf(0 to it.bytes)) } to 1
        var day = 0
        var left = limit - input.allowance.usedTodayBytes
        val out = ArrayList<RefreshStep>(steps.size)
        for (s in steps) {
            if (s.pack == null) {
                if (left <= 0) { day++; left = limit }
                out += s.on(listOf(day to s.bytes))
                left -= s.bytes
            } else {
                val spans = ArrayList<Pair<Int, Long>>()
                var rest = s.bytes
                while (rest > 0) {
                    if (left <= 0) { day++; left = limit }
                    val take = minOf(left, rest)
                    spans += day to take
                    left -= take
                    rest -= take
                }
                out += s.on(spans.ifEmpty { listOf(day to 0L) })
            }
        }
        return out to day + 1
    }

    private fun RefreshStep.on(days: List<Pair<Int, Long>>) = RefreshStep(klass, tier, wantIds, cell, state, pack, bytes, days, part)
}
