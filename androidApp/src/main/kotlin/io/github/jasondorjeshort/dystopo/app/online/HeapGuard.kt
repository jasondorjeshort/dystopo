package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * T127 (finding 2026-10-21-direct-view-out-of-memory-after-a-tour): the Java heap against the phone's own DEM renders.
 *
 * A cold direct view (no pack, no server) renders up to [DirectSources.MAX_TILES_IN_FLIGHT] DEM tiles at once, each
 * holding decoded COG blocks and its window while it reads; on the 192 MB heap a fresh process barely fitted a Mont
 * Blanc z9 view, and one that had run the device tour, its decode caches full, ran out. Three things here bound it:
 *
 * - **The render admission** ([admits], asked by [RenderSlots] before each render takes a slot): the renders running
 *   are counted at what each may take ([RENDER_BYTES], [weightOf]), and a render starts while they fit, with it, in what the
 *   heap's max leaves after a reserve, the heap the process holds without renders ([baseBytes]: read when a render
 *   starts with none running, and after a trim with none running) and the decoded blocks' cap, and while the heap has
 *   that much spare now. One always may run. A first try that counted only the heap used at admission let ten renders in
 *   at the start of a cold view, before any had allocated, and they grew past the heap together (T127's PR).
 * - **Trims**: the in-memory caches outside the disk caches (the decoded DEM tiles of the packs', the online and the
 *   direct pyramids, the cliff tiles' memo; T138: the decoded COG blocks and the geoid offset memo) are dropped by [trim]:
 *   on the application's `onTrimMemory` (`DystopoApp`; the activity is stopped while the app is in the background, so
 *   its own callback is not reached) and before a render when the heap is short ([renderLimit] schedules one, at most
 *   every [PRESSURE_TRIM_EVERY_MS], followed by a collection). Every cache refills from its disk cache.
 * - **The record** ([json], `GET /online` `direct.memory`): the heap now, the process's peak, the peak of each render
 *   burst (sampled every [SAMPLE_MS] while renders run, and at each render's start and end), the limit and the trims.
 *
 * The caches register their trim with [register] (the tile service, the direct sources); a hook returns the bytes it
 * dropped, as well as it knows them. The policy is pure and tested ([admits] with [Heap], `HeapGuardTest`).
 *
 * T143, the record for Settings › About and advanced › Diagnostics (`settings/Diagnostics.kt`, `GET /diagnostics`):
 * [rendersAdmitted] and [rendersWaited], [droppedBytes] over every trim, and every `onTrimMemory` level as it arrives
 * ([lastSignalLevel], [lastSignalAt], [signals]): from API 34 the system delivers only `TRIM_MEMORY_UI_HIDDEN` and
 * `TRIM_MEMORY_BACKGROUND`, so the level is recorded before (and whatever) the trim policy decides, and the policy is
 * unchanged. A rise of the process's peak and each level go to the persisted high-water mark
 * ([io.github.jasondorjeshort.dystopo.app.settings.HeapMark], raise-only, its own writes rate-limited); no timer.
 *
 * T149 (finding 2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone), the builders: the routing graph and the
 * search index each ask [admitBuild] for their estimated peak before building, a weight-only admission beside the
 * render-shaped [admitNow]: admitted when the estimate fits the heap free now ([Heap.spareBytes], never the maximum),
 * else after a [trim], else after up to [BUILD_WAIT_MS] of waiting, else refused ([admitWeight], pure and tested). Builds
 * take turns ([buildTurn]); a [Watch] samples the heap through each build for its peak. `recentBuilds` in [json].
 */
object HeapGuard {
    const val MB = 1L shl 20

    /**
     * What one direct render may take of the heap while it runs, besides the shared caches. Measured (T127): nine renders
     * of a cold Mont Blanc z8 view held 100 MB after a collection and churned 4 MB blocks on top, and at 16 MB a render
     * the heap still reached its max; at 24 MB (four at once on a fresh 192 MB process) cold z9 to z11 views still reached
     * 181 to 194 MB; at 32 MB (three) they peaked at 95 to 164 MB. Three make a cold z8 view slower (T127's PR).
     */
    const val RENDER_BYTES = 32L * MB

    /**
     * What a render may take: [RENDER_BYTES] at every zoom. A z12 render reads full-resolution blocks, as heavy as a
     * coarse render's overviews: counted at 12 MB, eight of them let a z11 view (whose 256-px DEM tiles are z12) reach
     * 193 MB of the 192 MB heap (T127's PR). [coarse] stays for a later split by zoom.
     */
    @Suppress("UNUSED_PARAMETER")
    fun weightOf(coarse: Boolean): Long = RENDER_BYTES

    /** Heap kept free besides the renders: for MapLibre's Java side, the request threads and the encoders. */
    const val RESERVE_MIN_BYTES = 24L * MB

    /** Below this much free heap (after the reserve) a render first asks for a trim. */
    const val PRESSURE_BYTES = RENDER_BYTES

    const val PRESSURE_TRIM_EVERY_MS = 5_000L
    const val SAMPLE_MS = 100L

    /** A heap reading: what is used now (garbage not yet collected included) and the most it may grow to. */
    data class Heap(val usedBytes: Long, val maxBytes: Long) {
        val reserveBytes: Long get() = maxOf(RESERVE_MIN_BYTES, maxBytes / 8)

        /** Free heap for renders: the max less what is used and the reserve (negative when short). */
        val spareBytes: Long get() = maxBytes - usedBytes - reserveBytes

        companion object {
            fun now(): Heap = Runtime.getRuntime().let { Heap(it.totalMemory() - it.freeMemory(), it.maxMemory()) }
        }
    }

    /** What the renders may take together: the heap's max less the reserve, [baseBytes] and [cacheBytes]. Pure. */
    fun budgetBytes(heap: Heap, baseBytes: Long, cacheBytes: Long): Long = heap.maxBytes - heap.reserveBytes - baseBytes - cacheBytes

    /**
     * Whether a render that may take [weight] starts now, with [running] renders that may take [committed] together: always
     * when none runs; otherwise when [committed] plus [weight] fit the [budgetBytes] and [heap] has [weight] spare now. Pure, tested.
     */
    fun admits(heap: Heap, running: Int, committed: Long, weight: Long, baseBytes: Long, cacheBytes: Long): Boolean =
        running == 0 || (committed + weight <= budgetBytes(heap, baseBytes, cacheBytes) && heap.spareBytes >= weight)

    /** Whether a render should first ask for a trim: the spare heap below [PRESSURE_BYTES] and none in the last [PRESSURE_TRIM_EVERY_MS]. Pure, tested. */
    fun wantsTrim(heap: Heap, now: Long, lastTrimAt: Long): Boolean =
        heap.spareBytes < PRESSURE_BYTES && now - lastTrimAt >= PRESSURE_TRIM_EVERY_MS

    // ---- trims ----

    private class Hook(val name: String, val trim: () -> Long)

    private val hooks = CopyOnWriteArrayList<Hook>()

    /** A cache's trim: drops what it holds in memory (it refills from disk) and returns the bytes dropped, or 0. */
    fun register(name: String, trim: () -> Long) {
        hooks.removeAll { it.name == name }
        hooks += Hook(name, trim)
    }

    /** One trim: why, when, the heap before and after (after a collection when [collect]) and what each cache dropped. */
    data class Trim(
        val reason: String, val at: Long, val beforeBytes: Long, val afterBytes: Long, val dropped: Map<String, Long>, val ms: Long,
        /** The live heap before anything was dropped: used bytes after a collection and [LIVE_SETTLE_MS] (when [trim] measured it). */
        val liveBeforeBytes: Long? = null,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf("reason" to reason, "at" to at, "heapBeforeBytes" to beforeBytes, "liveBeforeTrimBytes" to liveBeforeBytes,
            "heapAfterBytes" to afterBytes, "droppedBytes" to dropped, "ms" to ms)
    }

    /** How long a live-heap reading waits after its collection (the collector finishes reference processing). */
    const val LIVE_SETTLE_MS = 200L

    /** The live heap now: a collection, a short wait, then the used bytes (garbage collected, so no longer counted). */
    fun liveBytes(): Long {
        System.gc()
        System.runFinalization()
        Thread.sleep(LIVE_SETTLE_MS)
        return Heap.now().usedBytes
    }

    private val recentTrims = ArrayDeque<Trim>()
    val trims = AtomicLong()

    /** T143: the bytes every trim's hooks reported dropped, summed since launch. */
    val droppedBytes = AtomicLong()
    val pressureTrims = AtomicLong()
    @Volatile var lastTrimAt = 0L
        private set

    /**
     * Runs every registered trim (a failing one is logged and skipped), then a collection when [collect]. With
     * [measureLive] it first reads the live heap ([liveBytes]) before anything is dropped (the application's trims do:
     * `tools/android-check.py`'s direct step bounds that figure, sent with `am send-trim-memory`).
     */
    @Synchronized
    fun trim(reason: String, collect: Boolean = true, measureLive: Boolean = false): Trim {
        val t0 = System.nanoTime()
        val before = Heap.now().usedBytes
        val live = if (measureLive) liveBytes() else null
        val dropped = LinkedHashMap<String, Long>()
        for (h in hooks) dropped[h.name] = runCatching(h.trim).onFailure { Log.w(TAG, "trim ${h.name} failed", it) }.getOrDefault(0L)
        if (collect) {
            System.gc()
            System.runFinalization()
        }
        val t = Trim(reason, System.currentTimeMillis(), before, Heap.now().usedBytes, dropped, (System.nanoTime() - t0) / 1_000_000, live)
        if (collect && runningNow() == 0) baseBytes = t.afterBytes // what the caches held is gone (read only with no render holding heap)
        lastTrimAt = t.at
        trims.incrementAndGet()
        droppedBytes.addAndGet(dropped.values.sum())
        synchronized(recentTrims) {
            recentTrims.addLast(t)
            while (recentTrims.size > 8) recentTrims.removeFirst()
        }
        Log.i(TAG, "trim ($reason): heap ${before / MB} -> ${t.afterBytes / MB} MB in ${t.ms} ms, dropped ${dropped.mapValues { it.value / MB }} MB")
        return t
    }

    /**
     * The application's `onTrimMemory` ([level] as `ComponentCallbacks2` gives it): from `TRIM_MEMORY_UI_HIDDEN` (the
     * app left the screen) up every in-memory cache goes; a level below (running, still in front) trims only while the
     * system says memory is low there (`TRIM_MEMORY_RUNNING_LOW` and above).
     * T143: every level is recorded first ([lastSignalLevel]; the heap sampled, the persisted mark told on the trim
     * thread, which reads the PSS and writes at `TRIM_MEMORY_UI_HIDDEN`); the policy above is unchanged.
     */
    fun onTrimMemory(level: Int) {
        val now = System.currentTimeMillis()
        lastSignalLevel = level
        lastSignalAt = now
        signals.incrementAndGet()
        sample()
        worker.execute { runCatching { io.github.jasondorjeshort.dystopo.app.settings.HeapMark.onSignal(level, now, peakBytes) }.onFailure { Log.w(TAG, "heap mark", it) } }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) worker.execute { trim("onTrimMemory $level", measureLive = true) }
    }

    /** T143: the last `onTrimMemory` level (-1 before the first), when it came, and how many came since launch. */
    @Volatile var lastSignalLevel = -1
        private set
    @Volatile var lastSignalAt = 0L
        private set
    val signals = AtomicLong()

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "heap-trim").apply { isDaemon = true } }
    private val pressureQueued = AtomicBoolean()

    /**
     * The heap the process holds without direct renders: read when a render is admitted with none running, lowered after
     * a trim (the first render of a process always finds none running, so it is read before any limit is taken).
     */
    @Volatile var baseBytes = 0L
        private set

    /** The decoded blocks' cap, set by the direct sources ([DirectSources.decodedCapBytes]). */
    @Volatile var cacheBytes = 0L

    @Volatile private var runningNow: () -> Int = { 0 }

    /** [admits] for a direct render now; asks for a trim (on its own thread) when the heap is short. */
    fun admitNow(running: Int, committed: Long, weight: Long, runningGetter: () -> Int): Boolean {
        runningNow = runningGetter
        val heap = Heap.now()
        if (running == 0) baseBytes = heap.usedBytes
        sample(heap.usedBytes)
        pressureTrim(heap, "heap short before a render")
        lastBudget = budgetBytes(heap, baseBytes, cacheBytes)
        val ok = admits(heap, running, committed, weight, baseBytes, cacheBytes)
        // T143: a render refused here waits and asks again (RenderSlots, every 50 ms); counted once per render.
        if (!ok && !waiting.get()) {
            waiting.set(true)
            rendersWaited.incrementAndGet()
        }
        return ok
    }

    /** T143: renders that started ([renderStarted]) and those the heap made wait first ([admitNow] refused them at least once). */
    val rendersAdmitted = AtomicLong()
    val rendersWaited = AtomicLong()

    /** Whether this thread's render was refused since it last started one (a render waits and starts on one thread). */
    private val waiting = ThreadLocal.withInitial { false }

    /**
     * A trim on its own thread when [heap] is short ([wantsTrim]): asked at each admission and, since the verifier's run
     * of T127 found none in a whole tour (an admission rarely lands on the moment the heap is short: three renders fill
     * the budget, so the next waits on the budget and is asked again only when one ends, after the collector has run),
     * by the sampler every [SAMPLE_MS] while renders run.
     */
    private fun pressureTrim(heap: Heap, reason: String) {
        if (!wantsTrim(heap, System.currentTimeMillis(), lastTrimAt) || !pressureQueued.compareAndSet(false, true)) return
        worker.execute {
            try {
                // Another thread's trim may have freed enough meanwhile.
                if (wantsTrim(Heap.now(), System.currentTimeMillis(), lastTrimAt)) {
                    pressureTrims.incrementAndGet()
                    trim(reason)
                }
            } finally {
                pressureQueued.set(false)
            }
        }
    }

    /** The renders' budget at the last admission ([budgetBytes]). */
    @Volatile var lastBudget = 0L
        private set

    // ---- T149: builders (the routing graph, the search index) ----

    /** How long a build waits for room after the trim before it is refused. */
    const val BUILD_WAIT_MS = 10_000L
    const val BUILD_WAIT_STEP_MS = 250L

    /**
     * One build's admission: whether it may start, the [estimateBytes] it asked for, the heap free for it at the decision
     * ([limitBytes]: [Heap.spareBytes], or the test limit), the [stage] that decided (`now`, `afterTrim`, `afterWait`,
     * `refused`, `forced`) and how long it [waitedMs] for room.
     */
    data class Admission(
        val name: String, val estimateBytes: Long, val limitBytes: Long, val admitted: Boolean, val stage: String,
        val trimmed: Boolean, val waitedMs: Long, val at: Long, val testLimit: Boolean = false,
    ) {
        val refused: Boolean get() = !admitted

        fun json(): Map<String, Any?> = linkedMapOf(
            "name" to name, "estimateBytes" to estimateBytes, "limitBytes" to limitBytes, "refused" to refused, "stage" to stage,
            "trimmed" to trimmed, "waitedMs" to waitedMs, "at" to at, "testLimit" to testLimit,
        )
    }

    /**
     * The admission policy for a build that may take [weight] (pure, `HeapGuardTest`): admitted when [weight] fits the
     * heap free now ([limit]); else [trim] once and look again; else look every [stepMs] until [waitMs] is spent (a
     * render burst ending frees its share); else refused. [limit] is read afresh at each look; [now] and [sleep] are
     * the clock. Builds never take the heap's maximum as their limit: the app holds part of it already.
     */
    fun admitWeight(
        name: String, weight: Long, limit: () -> Long, trim: () -> Unit, sleep: (Long) -> Unit, now: () -> Long,
        waitMs: Long = BUILD_WAIT_MS, stepMs: Long = BUILD_WAIT_STEP_MS, testLimit: Boolean = false,
    ): Admission {
        val t0 = now()
        fun result(ok: Boolean, stage: String, lim: Long, trimmed: Boolean) =
            Admission(name, weight, lim, ok, stage, trimmed, now() - t0, System.currentTimeMillis(), testLimit)
        var lim = limit()
        if (weight <= lim) return result(true, "now", lim, false)
        trim()
        lim = limit()
        if (weight <= lim) return result(true, "afterTrim", lim, true)
        while (now() - t0 < waitMs) {
            sleep(stepMs)
            lim = limit()
            if (weight <= lim) return result(true, "afterWait", lim, true)
        }
        return result(false, "refused", lim, true)
    }

    /** One build at a time across the app's builders (fair: the one that asked first goes first). */
    private val buildTurn = java.util.concurrent.Semaphore(1, true)

    /** Runs [block] when no other build runs (T149: the graph and the search index take turns). */
    fun <T> buildTurn(block: () -> T): T {
        buildTurn.acquire()
        try {
            return block()
        } finally {
            buildTurn.release()
        }
    }

    private val recentBuilds = ArrayDeque<Admission>()
    val buildsAdmitted = AtomicLong()
    val buildsRefused = AtomicLong()

    /**
     * [admitWeight] against this process's heap: the limit is [Heap.spareBytes] now (the heap's max less what is used
     * and the reserve), or [testLimit] when set (`POST /route/guard?maxBytes=`; then nothing waits, the limit does not
     * move); the trim is [trim] with a collection. [force] admits without asking (`POST /route/build?force=1`). T405: [waitMs]
     * (default [BUILD_WAIT_MS]) is how long a build too large for the heap waits; search's fewer-zoom tries after a refusal
     * pass 0.
     */
    fun admitBuild(name: String, weight: Long, force: Boolean = false, testLimit: Long? = null, waitMs: Long = BUILD_WAIT_MS): Admission {
        val a = if (force) {
            Admission(name, weight, testLimit ?: Heap.now().spareBytes, true, "forced", false, 0, System.currentTimeMillis(), testLimit != null)
        } else {
            admitWeight(
                name, weight, limit = { testLimit ?: Heap.now().spareBytes }, trim = { trim("before a build ($name)") },
                sleep = { Thread.sleep(it) }, now = { System.nanoTime() / 1_000_000 },
                waitMs = if (testLimit != null) 0 else waitMs, testLimit = testLimit != null,
            )
        }
        (if (a.admitted) buildsAdmitted else buildsRefused).incrementAndGet()
        synchronized(recentBuilds) {
            recentBuilds.addLast(a)
            while (recentBuilds.size > 8) recentBuilds.removeFirst()
        }
        Log.i(TAG, "build $name: ${a.stage}, estimate ${a.estimateBytes / MB} MB, limit ${a.limitBytes / MB} MB, waited ${a.waitedMs} ms")
        return a
    }

    /**
     * A heap watch over one build: samples the heap every [WATCH_MS] on its own thread until closed, keeping the build's
     * peak ([peakBytes], used bytes, garbage not yet collected included) beside the heap when it started; every reading
     * also goes to the process's peak ([sample]), so `GET /diagnostics` sees a build's peak.
     */
    class Watch internal constructor(name: String) : AutoCloseable {
        val startBytes: Long = Heap.now().usedBytes
        @Volatile var peakBytes: Long = startBytes
            private set
        private val stop = AtomicBoolean()
        private val thread = Thread({
            while (!stop.get()) {
                val u = Heap.now().usedBytes
                if (u > peakBytes) peakBytes = u
                sample(u)
                try { Thread.sleep(WATCH_MS) } catch (e: InterruptedException) { return@Thread }
            }
        }, "heap-watch-$name").apply { isDaemon = true; start() }

        override fun close() {
            stop.set(true)
            thread.interrupt()
            val u = Heap.now().usedBytes
            if (u > peakBytes) peakBytes = u
        }
    }

    const val WATCH_MS = 50L

    fun watch(name: String): Watch = Watch(name)

    // ---- the record: peaks per render burst ----

    /** A burst: renders from the first after an idle spell to the last before the next [BURST_GAP_MS] of none. */
    class Burst(val seq: Int, val startedAt: Long) {
        @Volatile var peakBytes = 0L
        @Volatile var endedAt = 0L
        val renders = AtomicLong()
        fun json(): Map<String, Any?> = linkedMapOf("seq" to seq, "startedAt" to startedAt, "endedAt" to endedAt.takeIf { it > 0 }, "renders" to renders.get(), "peakHeapBytes" to peakBytes)
    }

    const val BURST_GAP_MS = 2_000L
    private val bursts = ArrayDeque<Burst>()
    @Volatile private var current: Burst? = null
    @Volatile var peakBytes = 0L
        private set
    @Volatile private var busy: () -> Int = { 0 }
    private val sampling = AtomicBoolean()

    /** A heap reading into the process's peak and the current burst's; T143: a new peak is offered to the persisted mark. */
    fun sample(used: Long = Heap.now().usedBytes) {
        if (used > peakBytes) {
            peakBytes = used
            runCatching { io.github.jasondorjeshort.dystopo.app.settings.HeapMark.offer(used) }
        }
        current?.let { if (used > it.peakBytes) it.peakBytes = used }
    }

    /** A render starts ([rendering] counts the renders queued or running): opens a burst when none is, and samples while any runs. */
    fun renderStarted(rendering: () -> Int) {
        busy = rendering
        rendersAdmitted.incrementAndGet()
        waiting.set(false)
        synchronized(bursts) {
            val b = current
            if (b == null || (b.endedAt > 0 && System.currentTimeMillis() - b.endedAt > BURST_GAP_MS)) {
                val n = Burst((bursts.lastOrNull()?.seq ?: 0) + 1, System.currentTimeMillis())
                bursts.addLast(n)
                while (bursts.size > 16) bursts.removeFirst()
                current = n
            } else {
                b.endedAt = 0
            }
            current?.renders?.incrementAndGet()
        }
        sample()
        if (sampling.compareAndSet(false, true)) Thread(::sampleWhileBusy, "heap-sample").apply { isDaemon = true }.start()
    }

    /** A render ended: one more reading. */
    fun renderEnded() = sample()

    private fun sampleWhileBusy() {
        try {
            while (true) {
                val heap = Heap.now()
                sample(heap.usedBytes)
                if (busy() > 0) pressureTrim(heap, "heap short while rendering")
                if (busy() == 0) {
                    current?.let { if (it.endedAt == 0L) it.endedAt = System.currentTimeMillis() }
                    val ended = current?.endedAt ?: 0L
                    if (System.currentTimeMillis() - ended > BURST_GAP_MS) return
                }
                Thread.sleep(SAMPLE_MS)
            }
        } finally {
            sampling.set(false)
        }
    }

    /** `GET /online` `direct.memory`. */
    fun json(): Map<String, Any?> {
        val h = Heap.now()
        return linkedMapOf(
            "heapUsedBytes" to h.usedBytes, "heapMaxBytes" to h.maxBytes, "reserveBytes" to h.reserveBytes, "spareBytes" to h.spareBytes,
            "peakHeapBytes" to peakBytes, "renderBytes" to RENDER_BYTES,
            "budgetBytes" to lastBudget, "baseBytes" to baseBytes, "cacheBytes" to cacheBytes,
            "burstSeq" to synchronized(bursts) { bursts.lastOrNull()?.seq ?: 0 },
            "bursts" to synchronized(bursts) { bursts.map { it.json() } },
            "trims" to trims.get(), "pressureTrims" to pressureTrims.get(),
            "rendersAdmitted" to rendersAdmitted.get(), "rendersWaited" to rendersWaited.get(), "droppedBytes" to droppedBytes.get(), // T143
            "lastSignalLevel" to lastSignalLevel.takeIf { it >= 0 }, "lastSignalAt" to lastSignalAt.takeIf { it > 0 }, "signals" to signals.get(),
            "recentTrims" to synchronized(recentTrims) { recentTrims.map { it.json() } },
            "buildsAdmitted" to buildsAdmitted.get(), "buildsRefused" to buildsRefused.get(), // T149
            "recentBuilds" to synchronized(recentBuilds) { recentBuilds.map { it.json() } },
            "hooks" to hooks.map { it.name },
        )
    }

    private const val TAG = "DystopoHeap"
}
