package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.app.blocks.PackMigration
import java.util.concurrent.Executor

/**
 * T590: when the map files become areas ([PackMigration]) and are unpacked: at the first screen of a start ([begin]) and whenever a download of the
 * server's catalogue is over, however it ended ([arrived]). While one waits or runs ([FileAreas.Host.isHeld]) no map file is taken or unpacked: an unpacked map takes its size twice until a
 * later start deletes its file, and that room may be what the next download needs. The map is drawn from its file meanwhile. What was held goes on
 * at the [arrived] of the last one: the downloader says that a job is over before it calls, and [begin] is noted before its turn asks, so none is missed.
 */
internal class MapMoves(
    private val files: FileAreas,
    private val migration: PackMigration,
    /** One turn at a time. */
    private val worker: Executor,
    /** Before each turn: what the maps need first, and its notification where it may be long. */
    private val before: () -> Unit = {},
    private val broke: (Throwable) -> Unit = {},
) {
    /** Whether a turn runs now. */
    @Volatile var working = false
        private set

    /** Until [begin] no map file is touched. */
    @Volatile private var begun = false

    fun begin() {
        begun = true
        turn { files.begin() }
    }

    /** A catalogue download is done, failed, paused or cancelled. Before [begin] nothing: that one looks at all there is. */
    fun arrived() {
        if (begun) turn { files.goOn() }
    }

    private fun turn(first: () -> Unit) = worker.execute {
        working = true
        try {
            step(before)
            step(first)
            step { migration.run() }
        } finally {
            working = false
        }
    }

    private fun step(what: () -> Unit) {
        runCatching(what).onFailure(broke)
    }
}
