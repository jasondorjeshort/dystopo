package io.github.jasondorjeshort.dystopo.app.areas

/**
 * T573a: what goes with a pass of the loop beside its blocks: the job that the notification, the rows and the trips look at, and what is made
 * from an area's tiles.
 *
 * Before a tile changes the routes over the area are told, and the job is there. After the last one and once the record is written, for an area
 * that has all: what was made from an older elevation goes, and so do older tiles that still lie loose; its contours are made, once, if the
 * download was asked for with them. Then the job ends, and the area's routes are built before the next area begins ([building]). A pass that
 * asks nobody shows nothing and leaves everything else as it is.
 */
internal class LoopJobs(private val progress: LoopProgress, private val app: Around) {
    /** The rest of the app. */
    interface Around {
        /** The source, as a record names it. */
        val source: String

        /** [j] is the job now; whoever keeps the process alive for it is told. */
        fun begins(j: AreaDownload.Job)

        /** The versions of [r] are others than before: [newElevation], also of the elevation; [gone]: sources it no longer holds anything of. */
        fun renewed(r: Areas.Record, newElevation: Boolean, gone: Set<String>)
        fun contours(j: AreaDownload.Job)

        /** [j] is over and says how it ended; [r]: its record as it was written, null: the area went. */
        fun over(j: AreaDownload.Job, r: Areas.Record?, end: Reconciler.Ended)

        /** T583a: what was read of the ground at a point may be finer now: the readout, which keeps it for a while, looks again. */
        fun lookAgain()

        /** The routes of [id] are built if they are owed ([done]: the area has all), then [next] is called, at once or later, on any thread. */
        fun follow(id: String, done: Boolean, next: () -> Unit)

        /** The loop may go on. */
        fun wake()

        /** T617: a pass that asked nobody is over: it brought nothing, but may have written another size of its area. */
        fun counted()
    }

    /** The area that the next one waits for: its routes are being built. */
    @Volatile var building: String? = null
        private set

    /** [before]: the record as it was. */
    private class Under(val before: Areas.Record, val job: AreaDownload.Job)

    @Volatile private var under: Under? = null

    /** The job of the pass under way. */
    val job: AreaDownload.Job? get() = under?.job

    fun began(r: Areas.Record, cause: Reconciler.Cause) {
        if (cause == Reconciler.Cause.SILENT) return
        val auto = cause == Reconciler.Cause.REFRESH
        val trigger = when (cause) {
            Reconciler.Cause.TAP -> AreaDownload.TRIGGER_USER
            Reconciler.Cause.REFRESH -> AreaDownload.TRIGGER_REFRESH
            else -> TRIGGER_RESUME
        }
        val j = progress.begin(r, app.source, auto, trigger)
        j.versionsBefore = r.versions
        under = Under(r, j)
        app.begins(j)
    }

    fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended) {
        val u = under?.takeIf { it.job.id == id } ?: return if (r != null && end.silent) app.counted() else Unit
        val j = u.job
        try {
            if (r != null && end.reason == Reconciler.Reason.DONE && end.whole) finish(u, r)
        } finally {
            // T583a: whatever throws, the job is over: the map's tiles and the views go by it ([AreaDownload.at]).
            try {
                progress.end(j, r, end)
            } finally {
                under = null
                try {
                    app.over(j, r, end)
                } finally {
                    j.handedOn = true
                    app.lookAgain()
                }
            }
        }
        follow(id, j.state == "done")
    }

    private fun finish(u: Under, r: Areas.Record) {
        val j = u.job
        val old = u.before.versions
        j.versionsAfter = r.versions
        if (old.isNotEmpty() && old != r.versions) {
            val newElevation = r.versions.any { (source, v) -> old[source]?.get(ELEVATION).let { it != null && it != v[ELEVATION] } }
            app.renewed(r, newElevation, old.keys - r.versions.keys)
        }
        if (!r.contours) return
        j.state = "contours"
        runCatching { app.contours(j) } // what is not made now is made when it is looked at
    }

    /** [building] holds the loop until the routes are there; when they are at once, the loop goes on by itself. */
    private fun follow(id: String, done: Boolean) {
        val lock = Any()
        var during = true
        var called = false
        building = id
        app.follow(id, done) then@{
            val late = synchronized(lock) {
                if (called) return@then
                called = true
                building = null
                !during
            }
            if (late) app.wake()
        }
        synchronized(lock) { during = false }
    }

    /** The making of contours ends, for the area [id] or whichever; what the loop fetches ends by itself. */
    fun stop(id: String? = null) {
        job?.takeIf { it.state == "contours" && (id == null || it.id == id) }?.cancelled = true
    }

    companion object {
        /** An unfinished area that goes on by itself. */
        const val TRIGGER_RESUME = "resume"

        /** The elevation's name among a source's versions. */
        const val ELEVATION = "dem"
    }
}
