package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.blocks.BlockMover.Left
import io.github.jasondorjeshort.dystopo.app.blocks.BlockMover.State
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File

/**
 * T572b: one walk of the mover over all areas with loose tiles: their blocks once each, however many areas a block is in, the trunk
 * first ([CellBlocks.of]'s order), and after an area's last block its mark ([Areas.markBlocks]). There is no list of what is done: what
 * still lies loose is what is left to do, so a walk stopped anywhere is begun again and finds its place.
 *
 * Not walked: a map file's area, one this app cannot read, a kept read of peak names, what only a trip's corridor asks for, and an area
 * marked "May be cleared", as no budget clears a block. Nor one whose loose tiles are those its last whole walk left ([MoveNotes]).
 */
internal class BlockMovePass(
    /** The areas now; null while some may be missing. */
    private val records: () -> List<Areas.Record>?,
    private val area: (Areas.Record) -> MovingArea,
    private val held: BothStores,
    private val store: BlockStore,
    /** The copies there are loose tiles of as the walk begins. */
    private val names: List<String>,
    private val mover: BlockMover,
    private val notes: MoveNotes,
    private val ahead: MoveAhead,
    /** Writes down for these areas that their tiles move ([Areas.Record.moved]); false: it is not on the disk. */
    private val begin: (Collection<String>) -> Boolean,
    /** Marks an area as in blocks alone, where it is ([Areas.markBlocks]). */
    private val mark: (String) -> Unit,
    /** Asked before each block, with how many are done of how many: it waits while the mover must; false: stop here. */
    private val next: (done: Int, of: Int) -> Boolean,
    /** What became of a block. */
    private val told: (BlockMover.End) -> Unit = {},
    /** Whether an area is a trip's corridor, by who asks for it ([Areas.isTrips]). */
    private val isTrips: (Areas.Record) -> Boolean,
) {
    enum class Stop {
        /** Every block was looked at. */
        DONE,

        /** No area has anything to look at. */
        NOTHING,

        /** [next] said so. */
        STOPPED,

        /** The phone is full. */
        FULL,

        /** The list, the index or the ledger cannot be read whole. */
        UNSURE,

        /** The areas could not be saved. */
        UNSAVED,
    }

    private class Walked(var area: MovingArea, val left: MutableSet<BlockKey>) {
        /** A reason to come back at the next start: something may go better then. */
        var again = false
    }

    fun run(): Stop {
        val all = records() ?: return Stop.UNSURE
        val walked = LinkedHashMap<String, Walked>()
        for (r in all) if (moves(r, isTrips)) {
            val a = area(r)
            val rest = a.rest(held.loose, names)
            if (!r.moved || notes.rest(r.id) != rest.sum) walked[r.id] = Walked(a, HashSet(rest.blocks))
        }
        if (walked.isEmpty()) return Stop.NOTHING
        if (!begin(walked.keys)) return Stop.UNSAVED
        val order = ordered(walked.values.flatMapTo(HashSet()) { it.left })
        var stop = Stop.DONE
        ahead.during(walked.keys.toList()) { passed ->
            fun over(key: BlockKey?) {
                for ((id, w) in walked.entries.toList()) if ((key == null || w.left.remove(key)) && w.left.isEmpty()) {
                    walked.remove(id)
                    ended(w)
                    passed(id)
                }
            }
            over(null) // with nothing loose an area may still lack its mark
            for ((n, key) in order.withIndex()) {
                one(key, n, order.size, walked, passed)?.let { stop = it; return@during }
                over(key)
            }
        }
        return stop
    }

    /** Moves block [key], again where the areas changed under it; null when the walk goes on. */
    private fun one(key: BlockKey, done: Int, of: Int, walked: MutableMap<String, Walked>, passed: (String) -> Unit): Stop? {
        var tries = 0
        while (true) {
            if (!next(done, of)) return Stop.STOPPED
            if (!follow(walked, passed)) return Stop.UNSURE
            val on = walked.values.filter { key in it.left }
            if (on.isEmpty()) return null
            val ends = mover.move(key, on.map { it.area })
            ends.forEach(told)
            for (w in on) {
                if (ends.any { it.state == State.BAD || it.state == State.UNSYNCED || Left.UNREADABLE in it.left || Left.UNSYNCED in it.left }) w.again = true
            }
            when {
                ends.any { it.state == State.FULL } -> return Stop.FULL
                ends.any { it.state == State.UNSURE } -> return Stop.UNSURE
                ends.none { it.state == State.AGAIN } -> return null
                ++tries == TRIES -> { on.forEach { it.again = true }; return null }
            }
        }
    }

    /** Takes over what the user, or a download the walk waited for, changed of the areas; false when the list cannot be read. */
    private fun follow(walked: MutableMap<String, Walked>, passed: (String) -> Unit): Boolean {
        val now = records() ?: return false
        if (now === lastList) return true
        lastList = now
        val byId = now.associateBy { it.id }
        for ((id, w) in walked.entries.toList()) {
            val r = byId[id]
            if (r == null || !moves(r, isTrips)) {
                walked.remove(id)
                passed(id)
            } else if (r.copy(moved = true) != w.area.r.copy(moved = true)) w.area = area(r)
        }
        return true
    }

    private var lastList: List<Areas.Record>? = null

    /**
     * After an area's last block: the mark, where nothing its download takes is loose and blocks hold all of that. One with a hole keeps none, so its
     * row and the chip stay as they were until its next Update, which asks for that tile. What stays for good is noted, so that no
     * later start looks at it.
     */
    private fun ended(w: Walked) {
        if (w.again) return
        val r = records()?.firstOrNull { it.id == w.area.r.id } ?: return
        val a = area(r)
        val rest = a.rest(held.loose, names)
        if (r.state == "done" && r.raise == null && a.inBlocksWhole() && !a.lacksLoose(rest.blocks, names)) mark(r.id)
        notes.rest(r.id, rest.sum)
    }

    companion object {
        /** How often a block is begun whose areas change under it. */
        const val TRIES = 3

        /** Whether the loose tiles of [r] move (T572b's design, D2): a trip's corridor does not, an area of the user's that a trip joined does. T576: nor those in an area that this app made, which only a view left there. Pure. */
        fun moves(r: Areas.Record, isTrips: (Areas.Record) -> Boolean): Boolean = r.pack == null && r.opaque == null && r.pinned && !r.blocksOnly && !r.madeInBlocks && !Areas.peakNames(r) && !isTrips(r)

        private fun ordered(keys: Collection<BlockKey>): List<BlockKey> {
            val b = CellSet.Builder()
            for (k in keys) Cells.keyOf("", k.layer.route, k.z, k.x, k.y).let { b.add(it, Cells.bit(it, k.x, k.y)) }
            return CellBlocks.of(b.build()).map { it.key }
        }
    }
}

/**
 * T572b: what the mover keeps between two starts, in [file]: of each area what its last whole walk left loose ([MovingArea.Rest.sum]), and
 * how long it worked on which day with the app off the screen. Lost, it costs one more look and gives a day's hour again.
 */
internal class MoveNotes(private val file: File) {
    private val rests = HashMap<String, Long>()
    private var day = ""
    private var ms = 0L

    init {
        runCatching {
            val m = MiniJson.parseObject(file.readText())
            (m["rests"] as? Map<*, *>)?.forEach { (k, v) -> rests[k as String] = (v as String).toULong(16).toLong() }
            day = m["day"] as? String ?: ""
            ms = (m["ms"] as? Number)?.toLong() ?: 0L
        }
    }

    @Synchronized
    fun rest(id: String): Long? = rests[id]

    @Synchronized
    fun rest(id: String, sum: Long) {
        if (rests.put(id, sum) != sum) save()
    }

    /** The milliseconds worked off the screen on [today]. */
    @Synchronized
    fun spent(today: String): Long = if (today == day) ms else 0L

    @Synchronized
    fun spend(today: String, more: Long) {
        ms = spent(today) + more
        day = today
        save()
    }

    /** Areas that are gone are forgotten. */
    @Synchronized
    fun keep(ids: Set<String>) {
        if (rests.keys.retainAll(ids)) save()
    }

    private fun save() {
        runCatching {
            file.absoluteFile.parentFile?.mkdirs()
            ReplaceFile.write(file, MiniJson.encode(linkedMapOf("rests" to rests.toSortedMap().mapValues { it.value.toULong().toString(16) }, "day" to day, "ms" to ms)))
        }
    }
}
