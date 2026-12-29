package io.github.jasondorjeshort.dystopo.app.areas

/**
 * T618: what the list of offline maps cost, on the phone's own clock, for `GET /areas/rows` ([AreaRoutes]' comment): each opening's time from the tap to
 * the first rows drawn and to the first list whose every figure was counted, and what the reads took while it was open.
 */
internal object SheetTimes {
    /** The time of each part of one read of the list's inputs, in ms. */
    class Parts {
        val ms = LinkedHashMap<String, Double>()

        inline fun <T> of(name: String, read: () -> T): T {
            val t = System.nanoTime()
            return try { read() } finally { ms.merge(name, (System.nanoTime() - t) / 1e6, Double::plus) }
        }

        fun json(): Map<String, Any?> = ms.mapValues { Math.round(it.value * 10) / 10.0 }
    }

    /** One opening; all times in ns of [System.nanoTime]. */
    class Opening(val from: Long) {
        var rowsAt = 0L
        var countedAt = 0L
        var closedAt = 0L
        var reads = 0
        var readNs = 0L
        var countNs = 0L
        var heldNs = 0L // that a debug route held the counts back
        var first: Parts? = null
        /** What each row said, by the row, one after the other: its closed line, or its state where that has none. */
        val said = LinkedHashMap<String, MutableList<String>>()

        fun json(): Map<String, Any?> {
            fun since(at: Long) = if (at == 0L) null else (at - from) / 1_000_000
            val open = (if (closedAt == 0L) System.nanoTime() else closedAt) - from
            return linkedMapOf(
                "rowsMs" to since(rowsAt), "countedMs" to since(countedAt), "openMs" to open / 1_000_000, "closed" to (closedAt != 0L), "reads" to reads,
                "readMs" to readNs / 1_000_000, "countMs" to countNs / 1_000_000, "heldMs" to heldNs / 1_000_000, "first" to first?.json(), "said" to said.mapValues { it.value.toList() },
            )
        }
    }

    private val openings = ArrayDeque<Opening>()

    /** The tap; [again]: by the screen as it is drawn, for a way in that did not say so. */
    @Synchronized
    fun opened(again: Boolean = false) {
        if (again && openings.lastOrNull()?.let { it.closedAt == 0L } == true) return
        openings.addLast(Opening(System.nanoTime()))
        while (openings.size > KEPT) openings.removeFirst()
    }

    @Synchronized
    fun closed() = now { if (closedAt == 0L) closedAt = System.nanoTime() }

    /** The rows are on the screen. */
    @Synchronized
    fun drawn() = now { if (rowsAt == 0L) rowsAt = System.nanoTime() }

    @Synchronized
    fun counted() = now { if (countedAt == 0L) countedAt = System.nanoTime() }

    @Synchronized
    fun read(ns: Long, parts: Parts) = now {
        reads++
        readNs += ns
        if (first == null) first = parts
    }

    @Synchronized
    fun counting(ns: Long, held: Long = 0L) = now { countNs += ns; heldNs += held }

    /** The rows as the sheet draws them. */
    @Synchronized
    fun said(rows: List<OfflineMapList.Row>) = now {
        for (r in rows) { val line = r.stateLine ?: r.state; said.getOrPut(r.id) { ArrayList() }.let { if (it.lastOrNull() != line && it.size < SAID) it += line } }
    }

    @Synchronized
    fun json(): List<Map<String, Any?>> = openings.map { it.json() }

    private inline fun now(f: Opening.() -> Unit) {
        openings.lastOrNull()?.takeIf { it.closedAt == 0L }?.f()
    }

    private const val KEPT = 12
    private const val SAID = 120
}
