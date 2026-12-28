package io.github.jasondorjeshort.dystopo.areas

/** T443i: where tiles come from, as the ranker sees it (ADR 0060, ADR 0074). */
enum class RefreshMode(val key: String) {
    /** A server of the user's own: automatic work allowed. */
    SERVER("server"),

    /** The public vector source directly: taps only. */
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

    /** A new automatic run: the runs in which a block held back is tried once more ([BlockRefreshPlan]). */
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
 * T573a: everything [BlockRefreshPlan] reads, pure. [plan] says what stands how, over the blocks its `asked` names; [sets] what one want
 * asks of them; [heldBack] whether a block failed three passes in a row (the
 * app's ledger by block). [bytes] is what a need costs, by default all its tiles by [AreaManifest.estimate]; the caller, who knows the
 * tiles that are held or staged, may say less. [focus] is the wants under the view's centre and crossed by a navigated route; [trips]
 * each trip's start; [taps] the tapped downloads and Updates not yet done, in any order (the [trigger], when a tap, is added);
 * [versionSeenMs] when each layer's current version was first seen (without one, a block counts from when it was fetched); [heldBackTried]
 * the blocks held back that this automatic run has tried.
 */
class BlockRefreshInput(
    val wants: List<Want>,
    val sets: (Want) -> BlockSet,
    val plan: BlockPlan,
    val heldBack: (BlockKey) -> Boolean = { false },
    val bytes: (BlockNeed) -> Long = { BlockRefreshPlan.estimate(it) },
    val focus: Set<String> = emptySet(),
    val trips: Map<String, Long> = emptyMap(),
    val taps: List<RefreshTrigger.Tap> = emptyList(),
    val trigger: RefreshTrigger = RefreshTrigger.Open,
    val mode: RefreshMode = RefreshMode.SERVER,
    val allowance: RefreshAllowance = RefreshAllowance(),
    val nowMs: Long = 0L,
    val versionSeenMs: Map<BlockLayer, Long> = emptyMap(),
    val heldBackTried: Set<BlockKey> = emptySet(),
)

/**
 * T573a: one block to fetch, under the want [wantId] it is planned under (the first in the order that asks for it), in class [klass] (0
 * tapped, 1 automatic) and [tier] (1 to 3; 0 in class 0), on the local day [day] (0: the allowance's). [heldBack]: tried once more after
 * three failed passes. Only class 1 is [counted] against the day's allowance.
 */
class BlockRefreshStep(val klass: Int, val tier: Int, val wantId: String, val need: BlockNeed, val bytes: Long, val heldBack: Boolean, val day: Int = 0) {
    val counted: Boolean get() = klass == 1

    fun json(): Map<String, Any?> = linkedMapOf(
        "class" to klass, "tier" to tier, "want" to wantId, "block" to need.key.toString(), "depth" to need.depth,
        "state" to if (heldBack) "held-back" else need.state.name.lowercase(), "bytes" to bytes, "counted" to counted, "day" to day,
    )
}

/**
 * T573a (ADR 0060's order as amended 2026-12-05): the one order in which the areas' blocks are fetched. The unit is a block or a trunk
 * tile, with what the block plan says of it; a tap takes its whole area from any source, as its grant bounds it (ADR 0089 item 9); a
 * pack's update is not planned here.
 *
 * **Class 0, tapped:** the taps not yet done, in tap order, each its want's needs, never counted, all on day 0.
 *
 * **Class 1, automatic:** only from a server, with "Automatically" on; else [refused] says why and nothing is planned. By tier, as
 * [TIER_FOCUS], [TIER_TRIPS] (the sooner trip first; a want stale over [PROMOTE_AFTER_MS] too) and
 * [TIER_REST]; within a tier the want that is part-done, then the one with the block checked longest ago (a missing one is the
 * oldest), then by creation and id. A block that several wants share is planned once, at its best tier, to the depth all of them ask. One
 * held back is tried once in a new automatic run.
 *
 * **Within a want** the trunk, then what is missing or known to be better, then what is stale, the one fetched longest ago first.
 *
 * **A day at a time:** class 1 runs to the limit less today's use and stops after the block in hand, which is never split; each later
 * local day takes the whole limit. A block whose tiles all lie on the phone already costs nothing and waits for no day. [daysLeft] is
 * the days it needs, today counted; 0: nothing to do.
 */
class BlockRefreshPlan(val steps: List<BlockRefreshStep>, val localDay: Long, val daysLeft: Int, val refused: String?, val trigger: RefreshTrigger, val mode: RefreshMode) {
    val tapped: List<BlockRefreshStep> get() = steps.filter { it.klass == 0 }
    val automatic: List<BlockRefreshStep> get() = steps.filter { it.klass == 1 }

    /** What runs today: every tapped step and what the allowance lets through. */
    fun today(): List<BlockRefreshStep> = steps.filter { it.day == 0 }

    /** The bytes of class 1 planned on [day]. */
    fun countedBytes(day: Int): Long = automatic.filter { it.day == day }.sumOf { it.bytes }

    /** The local day class 1 finishes on; null when it has nothing to do. */
    val finishDay: Long? get() = if (daysLeft == 0) null else localDay + daysLeft - 1

    private val order: Comparator<BlockKey> by lazy {
        val rank = HashMap<BlockKey, Int>()
        for ((i, s) in steps.withIndex()) if (s.need.key !in rank) rank[s.need.key] = i
        compareBy<BlockKey>({ rank[it] ?: Int.MAX_VALUE }, { !it.isTrunk }, { it.z }, { it.layer.ordinal }, { it.y }, { it.x })
    }

    /** The plan's order over blocks: one that is planned by its first step, one that is not after them all. A total order. */
    fun order(): Comparator<BlockKey> = order

    /** For the devtool and a debug route: the counts, the bytes by class, tier and day, and the first [maxSteps] steps. */
    fun json(maxSteps: Int = 50): Map<String, Any?> {
        val a = automatic
        return linkedMapOf(
            "trigger" to trigger.key, "mode" to mode.key, "refused" to refused, "steps" to steps.size,
            "tapped" to linkedMapOf("steps" to tapped.size, "bytes" to tapped.sumOf { it.bytes }),
            "automatic" to linkedMapOf(
                "steps" to a.size, "bytes" to a.sumOf { it.bytes },
                "byTier" to (1..3).associate { t -> "T$t" to a.filter { it.tier == t }.let { linkedMapOf("steps" to it.size, "bytes" to it.sumOf { s -> s.bytes }) } },
                "heldBackRetried" to a.count { it.heldBack },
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
        fun plan(input: BlockRefreshInput): BlockRefreshPlan = BlockPlanner(input).run()

        /** The estimated bytes of all tiles of [need]. */
        fun estimate(need: BlockNeed): Long = (need.key.z..need.depth).sumOf { z -> (1L shl 2 * (z - need.key.z)) * AreaManifest.estimate(need.key.layer.route, z) }
    }
}

/** T573a: one planning run ([BlockRefreshPlan.plan]). */
private class BlockPlanner(val input: BlockRefreshInput) {
    private val plan = input.plan

    /** What [BlockPlan] says of every block asked; one with nothing to do is there with its state, one without a source is not. */
    private val states: Map<BlockKey, BlockNeed> = LinkedHashMap<BlockKey, BlockNeed>().also { m -> plan.standings().forEach { m[it.key] = it } }

    private fun ownOf(w: Want): List<BlockNeed> = input.sets(w).walk().mapNotNull { (key, _) -> states[key] }.toList()

    private fun toFetch(n: BlockNeed, retry: Boolean): Boolean = n.state != BlockState.MET && (!input.heldBack(n.key) || retry && n.key !in input.heldBackTried)

    /** When a copy of [key] was last fetched. */
    private fun fetched(key: BlockKey): Long = plan.copies(key).maxOfOrNull { it.fetchedAtMs } ?: 0L

    private fun ordered(needs: List<BlockNeed>): List<BlockNeed> = needs.sortedWith(
        compareBy<BlockNeed>({ !it.key.isTrunk }, { it.state == BlockState.STALE }, { if (it.state == BlockState.STALE) fetched(it.key) else 0L }), // and else as the set is walked
    )

    fun run(): BlockRefreshPlan {
        val done = HashSet<BlockKey>()
        val tapped = ArrayList<BlockRefreshStep>()
        val byId = input.wants.associateBy { it.id }
        for (tap in (input.taps + listOfNotNull(input.trigger as? RefreshTrigger.Tap)).sortedBy { it.atMs }.distinctBy { it.wantId }) {
            val w = byId[tap.wantId] ?: continue
            for (n in ordered(ownOf(w).filter { done.add(it.key) && toFetch(it, retry = false) })) tapped += BlockRefreshStep(0, 0, w.id, n, input.bytes(n), heldBack = false)
        }
        val refused = when {
            input.mode == RefreshMode.DIRECT -> BlockRefreshPlan.REFUSED_DIRECT
            input.mode == RefreshMode.PUBLIC -> BlockRefreshPlan.REFUSED_PUBLIC
            !input.allowance.automatic -> BlockRefreshPlan.REFUSED_OFF
            else -> null
        }
        val (auto, days) = byDay(if (refused == null) automatic(done) else emptyList())
        return BlockRefreshPlan(tapped + auto, input.allowance.localDay, days, refused, input.trigger, input.mode)
    }

    private class Item(val tier: Int, val tripStart: Long, val started: Boolean, val oldest: Long, val want: Want, val needs: List<BlockNeed>)

    /** Class 1 without the blocks of the taps, [done]: the wants in their order, each block once. */
    private fun automatic(done: MutableSet<BlockKey>): List<BlockRefreshStep> {
        val retry = input.trigger.newAutomaticRun
        val items = ArrayList<Item>()
        for (w in input.wants) {
            if (w.pack != null || !w.flags.keep) continue
            val own = ownOf(w).filter { it.key !in done }
            val needs = own.filter { toFetch(it, retry) }
            if (needs.isEmpty()) continue
            val tier = tierOf(w, needs.filter { it.state == BlockState.STALE }.minOfOrNull { staleSince(it.key) })
            val trip = if (tier == BlockRefreshPlan.TIER_TRIPS) w.asks.mapNotNull { a -> a.tripId?.let { input.trips[it] } }.minOrNull() else null
            val oldest = needs.minOf { if (it.state == BlockState.MISSING) 0L else fetched(it.key) }
            items += Item(tier, trip ?: Long.MAX_VALUE, own.any { it.state == BlockState.MET }, oldest, w, needs)
        }
        items.sortWith(compareBy<Item>({ it.tier }, { it.tripStart }, { !it.started }, { it.oldest }, { it.want.createdAt }, { it.want.id }))
        return items.flatMap { item -> ordered(item.needs.filter { done.add(it.key) }).map { BlockRefreshStep(1, item.tier, item.want.id, it, input.bytes(it), input.heldBack(it.key)) } }
    }

    private fun tierOf(w: Want, staleSince: Long?): Int = when {
        w.id in input.focus || w.asks.any { it.reason == AskReason.NAVIGATION } -> BlockRefreshPlan.TIER_FOCUS
        w.asks.any { it.reason == AskReason.TRIP } -> BlockRefreshPlan.TIER_TRIPS
        staleSince != null && input.nowMs - staleSince > BlockRefreshPlan.PROMOTE_AFTER_MS -> BlockRefreshPlan.TIER_TRIPS
        else -> BlockRefreshPlan.TIER_REST
    }

    /** Behind a version: since that was first seen, or else since the block was fetched. By age: since the day it passed it. */
    private fun staleSince(key: BlockKey): Long {
        val made = fetched(key)
        return if (plan.offer(key)?.version == BlockVersion()) made + key.layer.maxAgeMs else maxOf(made, input.versionSeenMs[key.layer] ?: made)
    }

    private fun byDay(steps: List<BlockRefreshStep>): Pair<List<BlockRefreshStep>, Int> {
        if (steps.isEmpty()) return steps to 0
        val limit = input.allowance.limitBytes ?: return steps to 1
        var day = 0
        var left = limit - input.allowance.usedTodayBytes
        val out = steps.map { s ->
            if (s.bytes > 0L && left <= 0) { day++; left = limit }
            left -= s.bytes
            BlockRefreshStep(s.klass, s.tier, s.wantId, s.need, s.bytes, s.heldBack, if (s.bytes > 0L) day else 0)
        }
        return out to day + 1
    }
}
