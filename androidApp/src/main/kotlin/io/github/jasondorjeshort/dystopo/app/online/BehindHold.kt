package io.github.jasondorjeshort.dystopo.app.online

/**
 * T602: what is to be fetched behind the tiles a view was answered with ([OnlineTiles.fetchBehind]) waits here until the view's
 * picture is whole: started at once, those fetches took the threads the picture's own elevation and lines were waiting for.
 *
 * They go once the picture is whole or the map says it is at rest, once the app leaves the screen, and in any case when the picture gets no
 * further: nothing asked for and no tile for [quietMs], or [mostMs] gone by (a tile that fails, no network). A camera move drops
 * nothing: what waited for the old view then waits for the new one's picture. A map that moves on and on (it follows a moving
 * position, a turn a second or more) ends the wait [endMs] after the oldest was asked for, whatever the camera does. More than [keep]
 * are never held; the oldest go. Thread-safe, pure, tested; [BehindStarts] hands on what goes.
 */
class BehindHold<T>(private val quietMs: Long = QUIET_MS, private val mostMs: Long = MOST_MS, private val keep: Int = KEEP, private val endMs: Long = END_MS) {
    /** What the map says of itself at a look; times in elapsed ms, 0 for never. */
    class View(val whole: Boolean, val idle: Boolean, val moving: Boolean, val onScreen: Boolean, val pending: Int, val lastTileAt: Long, val lastCameraAt: Long) {
        /**
         * The picture gets no further since [since] or the last camera move, the later one: nothing asked for and no tile for [quietMs],
         * or [mostMs] gone by. A tile that fails, no network: such a view is never whole.
         */
        fun stuck(now: Long, since: Long, quietMs: Long = QUIET_MS, mostMs: Long = MOST_MS): Boolean {
            val from = maxOf(since, lastCameraAt)
            return !moving && (now - from >= mostMs || pending == 0 && now - maxOf(from, lastTileAt) >= quietMs)
        }

        /**
         * A refresh that has had something to draw for [waited] ms may start: the camera rests, and the view is [loaded] or gets no
         * further; after [END_MS] whatever the camera does (it follows a moving position). Of the elevation's batch and of the vector tiles
         * another copy answers, so an area's change shows without a network too.
         */
        fun refreshDue(now: Long, loaded: Boolean, waited: Long): Boolean = waited >= END_MS || !moving && (loaded || stuck(now, now - waited))
    }

    private class Held<T>(val at: Long, val what: T)

    private val held = ArrayDeque<Held<T>>()

    val size: Int @Synchronized get() = held.size

    @Synchronized
    fun any(which: (T) -> Boolean): Boolean = held.any { which(it.what) }

    /** [t] is asked for behind the view [v] at [now]; what to fetch at once ([t] itself where nothing holds it back). */
    @Synchronized
    fun ask(now: Long, v: View, t: T): List<T> {
        held.addLast(Held(now, t))
        return if (open(v)) all() else List((held.size - keep).coerceAtLeast(0)) { held.removeFirst().what }
    }

    /** What may go now, oldest first; it is held no more. */
    @Synchronized
    fun due(now: Long, v: View): List<T> {
        val first = held.firstOrNull() ?: return emptyList()
        return if (open(v) || v.stuck(now, first.at, quietMs, mostMs) || now - first.at >= endMs) all() else emptyList()
    }

    private fun open(v: View) = !v.onScreen || !v.moving && (v.whole || v.idle)

    private fun all(): List<T> = held.map { it.what }.also { held.clear() }

    companion object {
        const val QUIET_MS = 3_000L
        const val MOST_MS = 20_000L
        const val END_MS = 60_000L
        const val KEEP = 512
    }
}

/**
 * T628: a fetch behind that failed for want of its server waits here, without a thread, until the server's mark is over, and is then asked
 * for again: [most] times a tile, whose count [tries] its asker carries. More than [keep] are not held. Times in elapsed ms. Thread-safe, pure, tested.
 */
class BehindAgain<T>(private val most: Int = MOST, private val keep: Int = BehindHold.KEEP) {
    private class Due<T>(val at: Long, val what: T)

    private val waiting = ArrayList<Due<T>>()

    val size: Int @Synchronized get() = waiting.size

    /** How many were asked for again so far. */
    var asked = 0L
        @Synchronized get
        private set

    /** [t] failed at [now], asked for again [tries] times before; the server is marked down for [awayMs] more. When to look ([due]), in ms; null: [t] is given up. */
    @Synchronized
    fun add(now: Long, awayMs: Long, tries: Int, t: T): Long? {
        if (tries >= most || waiting.size >= keep) return null
        val wait = awayMs + AFTER_MS
        waiting += Due(now + wait, t)
        return wait
    }

    /** What is to be asked for now, in the order it failed; it is held no more. */
    @Synchronized
    fun due(now: Long): List<T> {
        val (go, stay) = waiting.partition { it.at <= now }
        waiting.clear()
        waiting += stay
        asked += go.size
        return go.map { it.what }
    }

    companion object {
        const val MOST = 3

        /** So long after the mark, or after one slow connect that made none. */
        const val AFTER_MS = 500L
    }
}

/**
 * T602: hands each tile [hold] lets go to [start]. One that cannot be started goes to [dropped], which must forget that it was asked
 * for, or no view would ever ask for it again; it keeps no other from starting. Pure, tested.
 */
class BehindStarts<T>(private val hold: BehindHold<T>, private val start: (T) -> Unit, private val dropped: (T, Throwable) -> Unit) {
    private val starting = java.util.concurrent.atomic.AtomicInteger()

    val size: Int get() = hold.size

    /** Some that [which] names wait, or are being started: no gap between the hold and the fetch. */
    fun any(which: (T) -> Boolean): Boolean = hold.any(which) || starting.get() > 0

    /** [t] is to be fetched behind [view], now or once its picture is whole. */
    fun ask(now: Long, t: T, view: () -> BehindHold.View) {
        val v = try {
            view()
        } catch (e: Throwable) {
            return dropped(t, e)
        }
        go { hold.ask(now, v, t) }
    }

    /** Starts what may go now. */
    fun look(now: Long, view: () -> BehindHold.View) {
        if (hold.size > 0) go { hold.due(now, view()) }
    }

    private fun go(due: () -> List<T>) {
        starting.incrementAndGet()
        try {
            for (t in due()) try {
                start(t)
            } catch (e: Throwable) {
                dropped(t, e)
            }
        } finally {
            starting.decrementAndGet()
        }
    }
}
