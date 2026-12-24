package io.github.jasondorjeshort.dystopo.app

/**
 * T565b: which copy answered each tile the map drew lately, so that a copy that comes to the phone (a download running, an
 * update) redraws the tiles it changes and no others.
 *
 * MapLibre asks for a tile once and keeps it, unless its answer expires; then it asks again with the answer's tag and draws the
 * tile again only when it gets another one. So a tile inside an area being downloaded expires after [EXPIRES_S] seconds, and the
 * repeated ask costs a look at the pick (304 where nothing changed). A tile drawn before the download began never expires:
 * [stale] finds those whose copy is another now, and the caller refreshes their source once, after which they do.
 * Pure, thread-safe, tested (`ServedTilesTest`).
 */
class ServedTiles(private val keep: Int = 400) {
    data class Tile(val kind: String, val z: Int, val x: Int, val y: Int)
    private class Answer(val copy: String?, val expires: Boolean)

    private val answers = object : LinkedHashMap<Tile, Answer>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Tile, Answer>?) = size > keep
    }

    /** Tiles answered 304, and tiles [stale] found, since the start (`GET /holdings` `picks`). */
    var unchanged = 0L
        private set
    var redrawn = 0L
        private set

    /** [tile] was answered from [copy] (null: from no copy that holds it, so cut from a wider one or not on the phone). */
    @Synchronized
    fun note(tile: Tile, copy: String?, expires: Boolean) {
        answers[tile] = Answer(copy, expires)
    }

    @Synchronized
    fun same() {
        unchanged++
    }

    /** The tiles of [inView] that do not expire and that [copyOf] answers from another copy now; each is told once. */
    fun stale(inView: (Tile) -> Boolean, copyOf: (Tile) -> String?): List<Tile> {
        val asked = synchronized(this) { answers.filter { !it.value.expires }.map { it.key to it.value } }
        val found = asked.filter { (t, a) -> inView(t) && copyOf(t).let { it != null && it != a.copy } }.map { it.first }
        synchronized(this) {
            for (t in found) answers.remove(t)
            redrawn += found.size
        }
        return found
    }

    @Synchronized
    fun json(): Map<String, Any?> = linkedMapOf("kept" to answers.size, "expiring" to answers.values.count { it.expires }, "unchanged" to unchanged, "redrawn" to redrawn)

    companion object {
        const val EXPIRES_S = 5
    }
}
