package io.github.jasondorjeshort.dystopo.app.areas

/**
 * T573a: the back-off, which spaces the runs of [Reconciler] that ask a source. A run that left something behind that may come by itself (the
 * source was away, tiles failed, the phone was full, something threw) shuts it for the first of [waits], and each such run after it that
 * fetched nothing for the next longer one. While it is shut a run carries releases out and asks nobody, whatever woke it. [later] is told when it
 * opens, for a timer of the owner's.
 *
 * The user's own act opens it and begins the waits anew; the system's start of the job and the app's opening open it ([lift]). What
 * only a user can mend (a cancel, a spent grant, the day's limit, blocks held back) shuts nothing.
 *
 * It is kept in memory: a new process begins with an opening or a job, and both open it.
 */
internal class Pace(
    private val now: () -> Long = System::currentTimeMillis,
    private val waits: List<Long> = ResumeCheck.BACKOFF_MS,
    private val later: (atMs: Long) -> Unit = {},
) {
    /** Runs in a row that left something behind and fetched nothing. */
    private var attempts = 0
    private var opens = 0L
    private var lifted = false

    // Of the run under way.
    private var ended = false
    private var got = false
    private var again = false

    /** Whether the run under way may ask nobody. */
    @Volatile var shut = false
        private set

    /** When it opens; null: it is open. A clock that was set back holds it for no longer than the longest wait. */
    val opensAt: Long? get() = synchronized(this) { opens.takeIf { val t = now(); t < it && t >= it - waits.last() } }

    /** The next run may ask. It is said once what the run is to do is stored, and before the run is asked for. */
    fun lift(byUser: Boolean) {
        synchronized(this) {
            lifted = true
            if (byUser) attempts = 0
        }
    }

    /** A run begins. */
    fun begins() {
        synchronized(this) {
            if (lifted) opens = 0L
            lifted = false
            shut = opensAt != null
            ended = false
            got = false
            again = false
        }
    }

    /** A pass over [area] is over. */
    fun ended(area: LoopArea, end: Reconciler.Ended) {
        synchronized(this) {
            ended = true
            if (end.fetched > 0) got = true
            if (leavesMore(area, end)) again = true
        }
    }

    /** The run is over; [broke]: something threw outside a pass. One that asked nobody changes nothing. */
    fun over(broke: Boolean) {
        val at = synchronized(this) {
            if (shut) return
            if (again || broke) {
                attempts = if (got) 1 else attempts + 1
                opens = now() + waits[(attempts - 1).coerceIn(waits.indices)]
            } else if (ended) attempts = 0
            opens.takeIf { again || broke }
        }
        at?.let(later)
    }

    private fun leavesMore(area: LoopArea, end: Reconciler.Ended): Boolean = when (end.reason) {
        Reconciler.Reason.NETWORK, Reconciler.Reason.FULL, Reconciler.Reason.DISK -> true
        // The automatic refresh takes an area once an opening, so only a tap or an unfinished area would ask again.
        Reconciler.Reason.FAILING, Reconciler.Reason.FAULT -> end.tap != null || !area.done
        Reconciler.Reason.DONE -> !end.silent && (end.tap != null || !area.done) && ((end.left ?: 0) > 0 || end.edges > 0)
        else -> false
    }
}
