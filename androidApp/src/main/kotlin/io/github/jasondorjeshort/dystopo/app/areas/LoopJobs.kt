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

        /** The routes of [id] are built if they are owed ([done]: the area has all), then [next] is called, at once or later, on any thread. */
        fun follow(id: String, done: Boolean, next: () -> Unit)

        /** The loop may go on. */
        fun wake()
    }

    /** The area that the next one waits for: its routes are being built. */
    @Volatile var building: String? = null
        private set

    /** The job of the pass under way. */
    val job: AreaDownload.Job? get() = null

    fun began(r: Areas.Record, cause: Reconciler.Cause): Unit = TODO("T573a")

    fun ended(id: String, r: Areas.Record?, end: Reconciler.Ended): Unit = TODO("T573a")

    /** The making of contours ends, for the area [id] or whichever; what the loop fetches ends by itself. */
    fun stop(id: String? = null): Unit = TODO("T573a")
}
