package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.IOException

/**
 * T573a (ADR 0089 item 9): the taps that wait for their area, and what each has spent of its grant, in one small [file]. A tap is on the
 * disk before anything is done for it, so it outlives the process; it goes when its area has nothing left to fetch, at a cancel and at a
 * Remove. A file that cannot be read means no tap: the public source is then asked nothing.
 *
 * **The grant.** One tap allows [AreaLimit.DIRECT_MAX_TILES] requests to the public map host and [AreaLimit.DIRECT_MAX_BYTES] from it, over
 * every stop, kill and restart. A request is made only while the figure on the disk covers it ([take]): the requests are written ahead,
 * [TILES_AHEAD] at a time, and the bytes with room for the [inFlight] requests under way and a megabyte more ([countAhead]). So a kill
 * loses a part of the grant and never adds to it. Other hosts are counted beside it and bound nothing.
 *
 * [step] is called before each write and rename, for the tests. Any thread.
 */
internal class Asks(
    private val file: File,
    private val inFlight: Int = IN_FLIGHT,
    private val now: () -> Long = System::currentTimeMillis,
    private val step: (Step, File) -> Unit = { _, _ -> },
) {
    enum class Step { WRITE, RENAME }

    /** Who asked: the app too, once for the roads row a new area brings, which spends nothing of the user's tap. */
    enum class By(val key: String) { USER("user"), APP("app") }

    /** [largest]: the largest answer so far, which the room for those under way is made for. */
    data class Spent(val tiles: Long = 0L, val bytes: Long = 0L, val largest: Long = 0L)

    /** [spent] by host. */
    data class Tap(val area: String, val atMs: Long, val by: By = By.USER, val spent: Map<String, Spent> = emptyMap(), val with: String? = null)

    /** What is used now of one tap at one bounded host; the file has at least as much. */
    private class Used(var tiles: Long, var bytes: Long, var largest: Long)

    /** As the file has them. */
    private var taps: List<Tap> = read()
    private val used = HashMap<Pair<String, String>, Used>()

    /** The oldest first: the order they are done in. */
    val all: List<Tap> @Synchronized get() = taps

    @Synchronized
    fun of(area: String): Tap? = taps.firstOrNull { it.area == area }

    /**
     * A tap on [area], in the place of an older one of it and with a grant of its own; one [by] the app takes no other's place: what is there
     * stays, with what it has spent. Thrown out of it: nothing is stored.
     */
    @Synchronized
    @Throws(IOException::class)
    fun tap(area: String, by: By = By.USER, with: String? = null): Tap {
        if (by == By.APP) of(area)?.let { return it }
        val t = Tap(area, now(), by)
        write(taps.filterNot { it.area == area } + t)
        used.keys.removeAll { it.first == area }
        return t
    }

    /** The tap on [area] is done with, or [only] that one, where another may have come since. Whether that is on the disk; if not, the next start does it once more and finds nothing to fetch. */
    @Synchronized
    fun drop(area: String, only: Tap? = null): Boolean {
        val t = of(area) ?: return true
        if (only != null && t.atMs != only.atMs) return true
        used.keys.removeAll { it.first == area }
        val rest = taps.filterNot { it.area == area }
        return try { write(rest); true } catch (e: IOException) { taps = rest; false }
    }

    /** The area [from] has the id [to] now: its tap, with what it has spent, goes along. */
    @Synchronized
    @Throws(IOException::class)
    fun rename(from: String, to: String) {
        if (from == to || of(from) == null) return
        write(taps.filterNot { it.area == to }.map { if (it.area == from) it.copy(area = to) else it })
        for ((k, u) in used.filterKeys { it.first == from }) { used -= k; used[to to k.second] = u }
    }

    /**
     * Whether one more request of [area]'s tap may go to the bounded [host] now; if so it is counted. False without a tap, with its grant
     * spent, and while the count cannot be written.
     */
    @Synchronized
    fun take(area: String, host: String): Boolean {
        val u = used(area, host) ?: return false
        if (u.tiles >= AreaLimit.DIRECT_MAX_TILES || AreaLimit.directBytesReached(u.bytes, u.largest, inFlight)) return false
        if (!cover(area, host, u, u.tiles + 1)) return false
        u.tiles++
        return true
    }

    /** The answer to a request that [take] allowed, of [bytes]. */
    @Synchronized
    fun got(area: String, host: String, bytes: Long) {
        val u = used(area, host) ?: return
        u.bytes += bytes
        u.largest = maxOf(u.largest, bytes)
        cover(area, host, u, u.tiles)
    }

    /** A request to a host that bounds nothing, counted for the row's figures; written with the next bounded one. */
    @Synchronized
    fun counted(area: String, host: String, bytes: Long) {
        taps = taps.map { t -> if (t.area != area) t else (t.spent[host] ?: Spent()).let { t.copy(spent = t.spent + (host to Spent(it.tiles + 1, it.bytes + bytes, maxOf(it.largest, bytes)))) } }
    }

    /** Whether anything is left of [area]'s grant at [host]. */
    @Synchronized
    fun left(area: String, host: String): Boolean = used(area, host)?.let { it.tiles < AreaLimit.DIRECT_MAX_TILES && !AreaLimit.directBytesReached(it.bytes, it.largest, inFlight) } ?: false

    /** Whether it was the requests that spent [area]'s grant at [host]; else its bytes. */
    @Synchronized
    fun outOfTiles(area: String, host: String): Boolean = used(area, host)?.let { it.tiles >= AreaLimit.DIRECT_MAX_TILES } ?: false

    /** After a start the figure on the disk is what was used. */
    private fun used(area: String, host: String): Used? {
        val t = of(area) ?: return null
        return used.getOrPut(area to host) { (t.spent[host] ?: Spent()).let { Used(it.tiles, it.bytes, it.largest) } }
    }

    /** Whether the file covers [tiles] requests, the bytes used and those that may be under way; it is written where it does not. */
    private fun cover(area: String, host: String, u: Used, tiles: Long): Boolean {
        val had = of(area)?.spent?.get(host) ?: Spent()
        if (tiles <= had.tiles && !countSaveDue(u.bytes, u.largest, inFlight, had.bytes)) return true
        val ahead = Spent(if (tiles <= had.tiles) had.tiles else minOf(tiles - 1 + TILES_AHEAD, AreaLimit.DIRECT_MAX_TILES), maxOf(had.bytes, countAhead(u.bytes, u.largest, inFlight)), u.largest)
        return try { write(taps.map { if (it.area == area) it.copy(spent = it.spent + (host to ahead)) else it }); true } catch (e: IOException) { false }
    }

    private fun write(next: List<Tap>) {
        file.parentFile?.mkdirs()
        step(Step.WRITE, file)
        ReplaceFile.write(file, MiniJson.encode(linkedMapOf("version" to VERSION, "taps" to next.map(::json)))) { a, b -> step(Step.RENAME, b); ReplaceFile.atomicRename(a, b) }
        taps = next
    }

    private fun json(t: Tap) = linkedMapOf("area" to t.area, "at" to t.atMs, "by" to t.by.key, "spent" to t.spent.mapValues { (_, s) -> listOf(s.tiles, s.bytes, s.largest) })

    private fun read(): List<Tap> = try {
        if (!file.isFile) emptyList() else {
            val m = MiniJson.parseObject(file.readText())
            require((m["version"] as Number).toInt() == VERSION)
            val clock = now()
            (m["taps"] as List<*>).map { v ->
                val t = v as Map<*, *>
                val spent = (t["spent"] as Map<*, *>).entries.associate { (host, s) -> host as String to (s as List<*>).map { (it as Number).toLong() }.let { (tiles, bytes, largest) -> Spent(tiles, bytes, largest) } }
                // One dated ahead of the clock was made now: it is not to wait behind every later one.
                Tap(t["area"] as String, minOf((t["at"] as Number).toLong(), clock), By.entries.first { it.key == t["by"] }, spent)
            }.sortedBy { it.atMs }
        }
    } catch (e: IOException) {
        emptyList()
    } catch (e: RuntimeException) {
        emptyList() // no JSON, or no taps
    }

    companion object {
        const val VERSION = 1
        const val TILES_AHEAD = 100L

        /** The app's requests under way at most: the size of the download's pool. */
        const val IN_FLIGHT = 6
    }
}

/**
 * T573a (T464 before): the bytes of a host's grant that the file names ahead of use: what [vectorBytes] came to, a tile as large as the largest
 * for each request that may be [inFlight], and [COUNT_SAVE_STEP]. A kill loses the grant that much, never the source more than its cap.
 */
internal fun countAhead(vectorBytes: Long, largestTile: Long, inFlight: Int): Long = vectorBytes + inFlight * largestTile + COUNT_SAVE_STEP

/** Whether the requests that may be [inFlight] could pass the count that is [saved]. */
internal fun countSaveDue(vectorBytes: Long, largestTile: Long, inFlight: Int, saved: Long): Boolean = vectorBytes + inFlight * largestTile >= saved

/** How far ahead of use the count is written, in bytes: a write of the file for each of these, not for each tile. */
internal const val COUNT_SAVE_STEP = 1_000_000L
