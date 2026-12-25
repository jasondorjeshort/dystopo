package io.github.jasondorjeshort.dystopo.app.online

/**
 * T602: what is to be fetched behind the tiles a view was answered with ([OnlineTiles.fetchBehind]) waits here until the view's
 * picture is whole: started at once, those fetches took the threads the picture's own elevation and lines were waiting for.
 *
 * They go once the picture is whole or the map says it is at rest, once the app leaves the screen, and in any case when the picture gets no
 * further: nothing asked for and no tile for [quietMs], or [mostMs] gone by (a tile that fails, no network). A camera move drops
 * nothing: what waited for the old view then waits for the new one's picture. More than [keep] are never held; the oldest go.
 * Thread-safe, pure, tested; [BehindRefresh] looks.
 */
class BehindHold<T>(private val quietMs: Long = QUIET_MS, private val mostMs: Long = MOST_MS, private val keep: Int = KEEP) {
    /** What the map says of itself at a look; times in elapsed ms, 0 for never. */
    class View(val whole: Boolean, val idle: Boolean, val moving: Boolean, val onScreen: Boolean, val pending: Int, val lastTileAt: Long, val lastCameraAt: Long)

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
        val since = maxOf(first.at, v.lastCameraAt)
        val stuck = !v.moving && (now - since >= mostMs || v.pending == 0 && now - maxOf(since, v.lastTileAt) >= quietMs)
        return if (open(v) || stuck) all() else emptyList()
    }

    private fun open(v: View) = !v.onScreen || !v.moving && (v.whole || v.idle)

    private fun all(): List<T> = held.map { it.what }.also { held.clear() }

    companion object {
        const val QUIET_MS = 3_000L
        const val MOST_MS = 20_000L
        const val KEEP = 512
    }
}
