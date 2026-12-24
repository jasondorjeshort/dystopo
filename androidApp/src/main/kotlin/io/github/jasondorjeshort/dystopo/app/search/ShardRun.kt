package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.search.SearchIndex
import io.github.jasondorjeshort.dystopo.search.SearchIndexBuilder
import io.github.jasondorjeshort.dystopo.search.SearchShard
import io.github.jasondorjeshort.dystopo.search.ShardKey
import java.io.IOException

/**
 * T580: brings the search shards up to date with the tiles the phone holds ([PickedPlaces]), one at a time.
 *
 * A shard whose stamp is the one it was built under costs nothing. Else its tiles are read and hashed: the same content (tiles moved
 * to another copy or into another file, a map switched off that another copy stands in for) only gives it the new stamp. Only a
 * shard with other tiles is built, and the old one answers until the new one is in place; so does one of another split level, and
 * one whose build the memory did not allow. One read at fewer zooms for want of memory asks for the memory at every run, and is
 * built when it now takes more of them. After an index that could not be saved the run builds no more. What is built is named by the
 * bytes that were read, so a tile that arrives under a build makes no wrong index: that shard is looked at again.
 *
 * [now] gives the tiles as they are at each look: switching, installing or removing a map opens all of them again and closes the
 * files read so far ([moved] is another then). A look or a build that fails for it is begun again, up to [TRIES] times.
 */
class ShardRun(
    private val store: ShardStore, private val now: () -> PickedPlaces, private val moved: () -> Any?, private val lookAt: (PickedPlaces, step: () -> Unit) -> PickedPlaces.Look, private val work: Work,
) {
    interface Work {
        /** At each block looked at and each tile read: waits while the app is off the screen. */
        fun checkpoint() {}
        fun looked(look: PickedPlaces.Look) {}

        /** The order the shards are brought up to date in: the least first. */
        fun order(s: SearchShard): Double = 0.0

        /** Runs a build in the app's one build turn. */
        fun turn(block: () -> Unit) = block()

        /** Asks for the memory to build [s], [bytes] its tiles' stored bytes by zoom: the zooms to read, all or fewer; null: not now. */
        fun admit(s: SearchShard, bytes: Map<Int, Long>): List<Int>? = s.zooms
        fun building(s: SearchShard, done: Int, total: Int) {}
        fun built(s: SearchShard, index: SearchIndex, why: String, ms: Long) {}

        /** [s] is up to date; [read]: its tiles were read to know, and nothing was built. */
        fun current(s: SearchShard, read: Boolean = false) {}
        fun refused(s: SearchShard) {}
        fun failed(s: SearchShard, e: Exception) {}
    }

    /** The maps were opened anew: what is being read is closed. */
    private class Moved : IOException("the maps were opened anew")

    /** Brings every shard up to date and returns the look it was done by. [rebuild]: builds them all, whatever they have. */
    fun all(rebuild: Boolean = false): PickedPlaces.Look {
        val left = if (rebuild) HashSet<ShardKey>() else null // those built by this run
        repeat(TRIES) {
            val was = moved()
            try { return pass(was, left) } catch (e: IOException) { if (moved() === was) throw e }
        }
        throw IOException("the maps were opened anew again and again")
    }

    /** Why an index of this pass could not be saved: the next ones would be built for nothing. */
    private var full: IOException? = null

    private fun pass(was: Any?, rebuilt: MutableSet<ShardKey>?): PickedPlaces.Look {
        fun step() { work.checkpoint(); if (moved() !== was) throw Moved() }
        val picked = now()
        val look = lookAt(picked, ::step)
        full = null
        work.looked(look)
        for (s in look.plan.shards.sortedBy(work::order)) {
            step()
            try {
                bring(picked, look, s, rebuilt, ::step)
            } catch (e: Exception) {
                if (moved() !== was) throw e as? IOException ?: Moved()
                if (e is InterruptedException) throw e
                work.failed(s, e) // one shard's fault keeps no other from its places
            }
        }
        for (k in replaced(store.all().keys, look.plan.keys)) store.remove(k)
        return look
    }

    private fun bring(picked: PickedPlaces, look: PickedPlaces.Look, s: SearchShard, rebuilt: MutableSet<ShardKey>?, step: () -> Unit) {
        val stamp = look.stamps.getValue(s.key)
        val had = store[s.key]
        val force = rebuilt != null && s.key !in rebuilt
        var same = false
        if (had != null && !force) {
            val read = had.stamp != stamp
            val zooms = if (had.fewerZooms) had.zooms.filter { it in s.zooms } else s.zooms
            same = !read || zooms == had.zooms && picked.tiles(look.plan, s, zooms, step).key() == had.key
            if (same) {
                if (read && picked.stamp(look.plan, s.key) == stamp) store.stamp(s.key, stamp)
                work.current(s, read)
                if (had.zooms.isNotEmpty()) return
            }
        }
        full?.let { if (same) return else throw it }
        work.turn {
            step()
            val zooms = work.admit(s, picked.bytesByZoom(look.plan, s)) ?: return@turn if (same) Unit else work.refused(s)
            if (same && zooms.size <= had!!.zooms.size) return@turn
            val t0 = System.nanoTime()
            val idx = SearchIndexBuilder(picked.tiles(look.plan, s, zooms, step), s.key.fileName) { d, n -> work.building(s, d, n) }.build(System.currentTimeMillis())
            step()
            val still = picked.stamp(look.plan, s.key) == stamp
            try { store.put(s.key, idx, if (still || s.tiles >= 0) stamp else "", zooms != s.zooms) } catch (e: IOException) { full = e; throw e }
            rebuilt?.add(s.key)
            work.built(s, idx, if (force) "requested" else if (had == null) "missing" else if (same) "more memory" else "its tiles changed", (System.nanoTime() - t0) / 1_000_000)
            work.current(s)
        }
    }

    /** Pure: of the shards [there] are, those of another split level whose ground the [planned] ones have by now. */
    private fun replaced(there: Set<ShardKey>, planned: Set<ShardKey>): List<ShardKey> =
        there.filter { k -> k !in planned && planned.filter { it.meets(k) }.let { over -> over.isNotEmpty() && over.all { it in there } } }

    companion object {
        const val TRIES = 4
    }
}
