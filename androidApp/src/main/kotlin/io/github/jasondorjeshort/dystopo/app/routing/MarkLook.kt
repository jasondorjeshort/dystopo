package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.BuildMark
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * T617: whether a graph whose mark is of another stamp than its area's is current all the same, found out by a look at its pieces alone: nothing is
 * built and no notification shown. The stamp holds the area's bytes, since a refresh may bring others under the same versions; a count of what was
 * there all along (the end of the move into blocks, a pass that found nothing to do, a Remove beside it) changes them too. A graph that is current gets
 * its mark at the area's stamp; one that is not stays owed, and is not looked at again at that stamp. Nothing of it is kept over a start: a mark that
 * a kill left behind is looked at when the next opening asks for what is owed.
 */
internal class MarkLook(
    /** The areas that are held whole. */
    private val areas: () -> List<Areas.Record>,
    private val mark: (String) -> BuildMark?,
    /** Whether the area's graph has all it needs and is of the tiles held now. */
    private val current: (Areas.Record) -> Boolean,
    /** Writes the mark in the place of the one that was read, if that is still there. */
    private val write: (id: String, was: BuildMark, now: BuildMark) -> Unit,
    /** Whether the area's graph is being looked up or built: the end of that writes a mark, and asks here again. */
    private val busy: (String) -> Boolean,
    private val thread: Executor,
    private val format: String,
) {
    /** The stamps at which a look found an area's graph not current. */
    private val stale = ConcurrentHashMap<String, String>()

    /** The areas that are to be looked at, or are now: what was built for them is there, and their rows say so until the look says otherwise. */
    @Volatile var looking: Set<String> = emptySet()
        private set

    /** The areas to look at: a graph was built in this app's format, for another stamp. */
    fun due(): List<Areas.Record> = areas().filter { r ->
        val m = mark(r.id)
        val stamp = AreaRouting.stampOf(r)
        m != null && m.word == BuildMark.BUILT && m.format == format && m.stamp != stamp && stale[r.id] != stamp && !busy(r.id)
    }

    /** Looks at those that are [due], on [thread], and then says whether one of them is stale; false, and nothing said, where none is due. */
    fun run(then: (stale: Boolean) -> Unit): Boolean {
        val ids = due().map { it.id }.toSet()
        if (ids.isEmpty()) return false
        synchronized(this) { looking = looking + ids }
        thread.execute {
            var left = false
            try {
                for (r in due()) if (!look(r)) left = true
            } finally {
                synchronized(this) { looking = looking - ids }
            }
            then(left)
        }
        return true
    }

    private fun look(r: Areas.Record): Boolean {
        val was = mark(r.id) ?: return true // dropped meanwhile: missing, which is not for a look to say
        val stamp = AreaRouting.stampOf(r)
        if (runCatching { current(r) }.getOrDefault(false)) write(r.id, was, BuildMark(stamp, BuildMark.BUILT, format))
        if (mark(r.id)?.stamp == stamp) return true
        stale[r.id] = stamp // also where the disk did not take the mark: no look after look
        return false
    }
}
