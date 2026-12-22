package io.github.jasondorjeshort.dystopo.app.online

import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * T527: a bounded pool of [workers] threads named [name], with a queue that never refuses ([submit] never throws: the
 * queue is unbounded and the pool is never shut down). A task is taken in [Task.rank] order, then in the order it came;
 * when taken it asks its `wanted` again and is dropped (its `onDrop` runs instead of its body) when nobody wants it any
 * more, as a render does at its permit ([RenderSlots]). [purge] drops the queued tasks nobody wants now. Its high-water
 * figures ([json]) go to `GET /online` `direct.pools`. Pure JVM, tested (`RenderQueueTest`).
 *
 * Before T527 the direct sources ran their requests and their contour renders on unbounded pools whose threads waited on
 * other tasks: a pan over a cold view far from any pack started hundreds of threads (issues #36 to #38).
 */
internal class WorkPool(val name: String, val workers: Int, threadPriority: Int = Thread.NORM_PRIORITY) {
    private val order = AtomicLong()
    private val queue = PriorityBlockingQueue<Runnable>()
    private val active = AtomicInteger()
    val peakActive = AtomicInteger()
    val peakQueued = AtomicInteger()
    val submitted = AtomicLong()
    val dropped = AtomicLong()
    private val executor = ThreadPoolExecutor(workers, workers, 30, TimeUnit.SECONDS, queue as BlockingQueue<Runnable>) { r ->
        Thread(r, name).apply { isDaemon = true; priority = threadPriority }
    }.apply { allowCoreThreadTimeOut(true) }

    /** One queued task: [rank] first (lower first), then the order it came in. */
    private inner class Task(val rank: Int, val wanted: () -> Boolean, val onDrop: () -> Unit, val body: () -> Unit) : Runnable, Comparable<Task> {
        val seq = order.incrementAndGet()
        private val taken = AtomicBoolean()

        override fun compareTo(other: Task): Int = if (rank != other.rank) rank.compareTo(other.rank) else seq.compareTo(other.seq)

        /** True for the one caller that takes the task (a worker, or [purge] dropping it). */
        fun take(): Boolean = taken.compareAndSet(false, true)

        override fun run() {
            if (!take()) return
            if (!runCatching(wanted).getOrDefault(true)) {
                drop()
                return
            }
            peakActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                body()
            } finally {
                active.decrementAndGet()
            }
        }

        fun drop() {
            dropped.incrementAndGet()
            runCatching(onDrop)
        }
    }

    /**
     * Queues [body]; a worker runs it unless [wanted] says no when the worker takes it, then [onDrop] runs instead. The body
     * must not wait on another task of this pool (the pool is bounded): it runs to its end on its own.
     */
    fun submit(rank: Int = 0, wanted: () -> Boolean = { true }, onDrop: () -> Unit = {}, body: () -> Unit) {
        submitted.incrementAndGet()
        executor.execute(Task(rank, wanted, onDrop, body))
        peakQueued.accumulateAndGet(queue.size, ::maxOf)
    }

    /** Drops the queued tasks whose `wanted` says no now (T527, on a contour tile's timeout); how many. */
    fun purge(): Int {
        var n = 0
        for (r in queue.toTypedArray()) {
            val t = r as? Task ?: continue
            if (runCatching(t.wanted).getOrDefault(true)) continue
            if (queue.remove(t) && t.take()) {
                t.drop()
                n++
            }
        }
        return n
    }

    /** Threads alive now, the most there were, the bound, tasks running and queued now and at most, submitted, dropped. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "threads" to executor.poolSize, "peakThreads" to executor.largestPoolSize, "bound" to workers,
        "active" to active.get(), "peakActive" to peakActive.get(), "queued" to queue.size, "peakQueued" to peakQueued.get(),
        "submitted" to submitted.get(), "dropped" to dropped.get(),
    )

    /** Threads alive now (for tests). */
    val threads: Int get() = executor.poolSize

    /** The most threads alive at once (for tests). */
    val peakThreads: Int get() = executor.largestPoolSize
}

/**
 * T527: one render per key, shared by everyone who asks for it while it is queued or running ([inFlight]). A render is a
 * leaf: its work waits on no other task. Two ways to ask:
 * - [submit] queues it on [pool] and returns its future at once (a contour tile's window, a synthesis's sources): a
 *   waiter composes futures with a timeout instead of spending a thread on each;
 * - [await] gets the result on the calling thread: a render nobody has started yet is claimed and run right here (a
 *   download's thread, a map request's, the sharpening's), so a caller that blocks anyway never waits behind the queue,
 *   and one already running is waited for.
 * Each asker brings its `wanted` (null: whatever the view does); the render is dropped as stale ([stale]) when the
 * worker takes it and none of its askers wants it. A finished render, made or failed, leaves [inFlight] before its future
 * completes, so the next ask after a failure or a drop makes a new render (Kotlin's `lazy`, which held these before,
 * re-ran the failed block once per waiter). Pure JVM, tested (`RenderQueueTest`).
 *
 * T554: an asker looks for a kept tile before it asks here, and a render can finish between the two: kept, then out of
 * [inFlight], so the asker finds neither and makes a new job. So a job looks once more ([kept]) when it is claimed and
 * takes what it finds instead of rendering. The work must keep its result before it returns: then a job made after another
 * left [inFlight] always finds that one's tile, and a tile that stays kept is rendered once.
 */
internal class SharedRenders<V>(private val pool: WorkPool, private val kept: (key: String) -> V?, private val stale: (key: String) -> Exception) {
    /** A render of [key]: its future, whether someone runs or dropped it, and its askers' `wanted`. */
    inner class Job(val key: String) {
        val future = CompletableFuture<V>()
        internal val claimed = AtomicBoolean()
        private val wants = ArrayList<(() -> Boolean)?>()

        internal fun add(wanted: (() -> Boolean)?) = synchronized(wants) { wants += wanted }

        /** True while one of its askers still wants it (one that asked with no `wanted` always does). */
        fun wanted(): Boolean = synchronized(wants) { wants.toList() }.any { it == null || runCatching(it).getOrDefault(true) }
    }

    private val inFlight = HashMap<String, Job>()

    /** Renders queued or running now. */
    val size: Int get() = synchronized(inFlight) { inFlight.size }

    operator fun contains(key: String): Boolean = synchronized(inFlight) { key in inFlight }

    /** The keys queued or running now. */
    fun keys(): Set<String> = synchronized(inFlight) { inFlight.keys.toSet() }

    /** The job queued or running for [key], or null; [wanted] joins its askers. */
    fun joinRunning(key: String, wanted: (() -> Boolean)?): Job? = synchronized(inFlight) { inFlight[key] }?.also { it.add(wanted) }

    private fun join(key: String, wanted: (() -> Boolean)?): Pair<Job, Boolean> {
        val (job, made) = synchronized(inFlight) {
            inFlight[key]?.let { it to false } ?: (Job(key).also { inFlight[key] = it } to true)
        }
        job.add(wanted)
        return job to made
    }

    /** Queues the render of [key] at [rank] unless it is queued or running already; its future. */
    fun submit(key: String, rank: Int, wanted: (() -> Boolean)?, work: (Job) -> V): CompletableFuture<V> {
        val (job, made) = join(key, wanted)
        if (made) pool.submit(rank, wanted = { job.claimed.get() || job.wanted() }, onDrop = { drop(job) }) { run(job, work) }
        return job.future
    }

    /** The render of [key] on this thread: claimed and run here unless another thread runs it (then waited for). Rethrows its failure. */
    fun await(key: String, wanted: (() -> Boolean)?, work: (Job) -> V): V {
        val (job, _) = join(key, wanted)
        run(job, work)
        try {
            return job.future.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun run(job: Job, work: (Job) -> V) {
        if (!job.claimed.compareAndSet(false, true)) return
        val result = try {
            kept(job.key) ?: work(job)
        } catch (e: Throwable) {
            finish(job)
            job.future.completeExceptionally(e)
            return
        }
        finish(job)
        job.future.complete(result)
    }

    /** A queued render nobody wants when a worker takes it (or [WorkPool.purge] finds it): failed with [stale]. */
    private fun drop(job: Job) {
        if (!job.claimed.compareAndSet(false, true)) return
        finish(job)
        job.future.completeExceptionally(stale(job.key))
    }

    private fun finish(job: Job) = synchronized(inFlight) { if (inFlight[job.key] === job) inFlight.remove(job.key) }
}

/**
 * T527 (D4): the synthesis pyramid's fetch above [top]'s ancestors: a tile of [top] is rendered ([render], on the thread that
 * synthesizes), an ancestor (the fill-in where the top tile has no data) comes only from [cached]: the walk rendered
 * ancestors nobody had asked for, one after another on that thread.
 */
internal fun synthesisFetch(top: Int, cached: (z: Int, x: Int, y: Int) -> ByteArray?, render: (z: Int, x: Int, y: Int) -> ByteArray?): (Int, Int, Int) -> ByteArray? =
    { z, x, y -> if (z < top) cached(z, x, y) else render(z, x, y) }

/** T527: a count of things at once and the most at once ([json]: `now`, `peak`). */
internal class Gauge {
    private val now = AtomicInteger()
    val peak = AtomicInteger()

    fun enter() {
        peak.accumulateAndGet(now.incrementAndGet(), ::maxOf)
        ProcessThreads.sample()
    }

    fun exit() {
        now.decrementAndGet()
    }

    val current: Int get() = now.get()

    fun json(): Map<String, Any?> = linkedMapOf("now" to now.get(), "peak" to peak.get())
}

/**
 * T527: the process's threads (`/proc/self/status` `Threads:`, every thread, the platform's included; the JVM's own count
 * where there is no `/proc`) now and the most seen, sampled at most every [SAMPLE_MS] by the direct sources' requests and
 * contour windows, and by `GET /online`.
 */
internal object ProcessThreads {
    const val SAMPLE_MS = 100L
    val peak = AtomicInteger()
    @Volatile private var lastAt = 0L

    /** Threads now: `/proc/self/status`, else the JVM's count. */
    fun count(): Int = runCatching {
        File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("Threads:") }.substringAfter(':').trim().toInt() }
    }.getOrElse { Thread.activeCount() }

    /** Reads [count] into [peak] unless it was read less than [SAMPLE_MS] ago. */
    fun sample() {
        val now = System.currentTimeMillis()
        if (now - lastAt < SAMPLE_MS) return
        lastAt = now
        peak.accumulateAndGet(count(), ::maxOf)
    }

    fun json(): Map<String, Any?> {
        val n = count()
        peak.accumulateAndGet(n, ::maxOf)
        return linkedMapOf("now" to n, "peak" to peak.get())
    }
}
