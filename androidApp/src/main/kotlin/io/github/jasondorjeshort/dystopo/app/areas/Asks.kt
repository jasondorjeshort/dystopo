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
 * T573b: the roads rows that a new area brings are asked for by the app, [Tap.with] the area's tap, and spend that tap's grant: it is one
 * figure, written into each of the taps that share it. What it does not reach goes on with the next tap on the area, or by a tap on the row.
 * A cancel or a Remove of the area ends what its tap brought ([end]); a row that another area's tap brought too goes on with that one's grant.
 *
 * T625: **an Update's tap** ([Tap.update]) renews also the tiles that are only old by age; any other brings what the area lacks. An Update whose tap ended
 * before it was done is remembered ([isUpdating]), and the area's next tap goes on with it, unless that says what it is, as a Save does.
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

    /** Who asked: the app too, for the roads row a new area brings ([Tap.with]) and for a trip's corridor. */
    enum class By(val key: String) { USER("user"), APP("app") }

    /** [largest]: the largest answer so far, which the room for those under way is made for. */
    data class Spent(val tiles: Long = 0L, val bytes: Long = 0L, val largest: Long = 0L)

    /** [spent] by host, of its grant. [with]: the area whose tap brought this one and whose grant it spends; null: it has its own. [also]: the others that brought it. T625: [update]: it was an Update's, or the area lacked nothing at it. */
    data class Tap(val area: String, val atMs: Long, val by: By = By.USER, val spent: Map<String, Spent> = emptyMap(), val with: String? = null, val also: List<String> = emptyList(), val update: Boolean = false) {
        /** The area whose tap the grant is of. */
        val grant: String get() = with ?: area

        /** The areas whose taps brought it; none: it was asked for by itself. */
        val broughtBy: List<String> get() = listOfNotNull(with) + also
    }

    /** All that the file has. [ended]: the rows that lost their tap unfinished, each with the area it came with: the next tap on that one starts it again; [NOBODY] for one that was cancelled by itself. T625: [updating]: the areas whose Update's tap ended before the Update did. */
    private class Stored(val taps: List<Tap>, val ended: Map<String, String>, val updating: Set<String> = emptySet())

    /** What is used now of one grant at one bounded host; the file has at least as much. */
    private class Used(var tiles: Long, var bytes: Long, var largest: Long)

    /** As the file has it. */
    private var stored: Stored = read()
    private var taps: List<Tap>
        get() = stored.taps
        set(v) { stored = Stored(v, stored.ended, stored.updating) }
    /** By [Tap.grant] and host. */
    private val used = HashMap<Pair<String, String>, Used>()

    /** The last tap of this process on an area that has none now: an answer to it may be on its way still, and so may a roads row it brings. */
    private val gone = HashMap<String, Tap>()

    /** The oldest first: the order they are done in. */
    val all: List<Tap> @Synchronized get() = taps

    @Synchronized
    fun of(area: String): Tap? = taps.firstOrNull { it.area == area }

    /**
     * A tap on [area], in the place of an older one of it and with a grant of its own, which those it brought before share from now on; one [by]
     * the app takes no other's place: what is there stays, with what it has spent. [with]: it comes with the tap on that area and spends the
     * grant of that one, as far as it is left; brought by several, that of the one tapped last. What a cancel or a Remove of [area] ended is
     * asked for again. Thrown out of it: nothing is stored. T625: [update]: [Tap.update]; null: as the last one that did not get done ([isUpdating]).
     */
    @Synchronized
    @Throws(IOException::class)
    fun tap(area: String, by: By = By.USER, with: String? = null, update: Boolean? = null): Tap {
        val brought = with?.takeIf { by == By.APP && it != area }
        if (by == By.APP) of(area)?.let { old ->
            if (brought == null || old.with == null || brought in old.broughtBy) return old
            val n = old.handed(brought, old.also + old.with)
            write(taps.map { if (it === old) n else it })
            return n
        }
        val t = Tap(area, now(), by, if (brought == null) emptyMap() else (taps.firstOrNull { it.grant == brought } ?: gone[brought])?.spent.orEmpty(), brought, update = update ?: isUpdating(area))
        val again = if (brought == null) endedBy(area).filter { it != area && of(it) == null } else emptyList()
        write(
            taps.filterNot { it.area == area }.map { if (brought == null && area in it.broughtBy) (if (it.with == area) it else it.handed(area, it.broughtBy)).copy(spent = emptyMap()) else it } +
                again.map { Tap(it, now(), By.APP, with = area, update = isUpdating(it)) } + t,
            stored.ended - again.toSet() - area, stored.updating - again.toSet() - area,
        )
        if (brought == null) used.keys.removeAll { it.first == area }
        gone -= area
        return t
    }

    /** The tap [t] spends the grant of [to]'s from now on. An answer to it that is under way counts for neither, so that much is left for it in the one it had. */
    private fun Tap.handed(to: String, also: List<String>): Tap {
        for ((k, u) in used) if (k.first == grant) u.bytes += inFlight * u.largest
        return copy(with = to, also = also.distinct() - to, spent = (taps.firstOrNull { it.grant == to } ?: gone[to])?.spent ?: spent)
    }

    /**
     * The tap on [area] is done with, or [only] that one, where another may have come since. Whether that is on the disk; if not, the next start does it once more
     * and finds nothing to fetch. [unfinished]: something is left of a row that came with another area, and the next tap on that one asks for it again. T625: [done]: nothing is left of what it asked for; else an Update's is remembered.
     */
    @Synchronized
    fun drop(area: String, only: Tap? = null, unfinished: Boolean = false, done: Boolean = false): Boolean {
        val t = of(area) ?: return true
        if (only != null && t.atMs != only.atMs) return true
        gone[area] = t
        return put(taps.filterNot { it.area == area }, if (unfinished && t.with != null) stored.ended + (area to t.with) else stored.ended, if (t.update && !done) stored.updating + area else stored.updating - area)
    }

    /** T625: whether an Update of [area] is not done: under way, or its tap ended before it. */
    @Synchronized
    fun isUpdating(area: String): Boolean = of(area)?.update ?: (area in stored.updating)

    /** The rows that a cancel or a Remove of [area] takes the tap of: those that its tap alone brought. */
    @Synchronized
    fun brought(area: String): List<String> = taps.filter { it.broughtBy == listOf(area) }.map { it.area }

    /** The rows that a tap on [area] would ask for again. */
    @Synchronized
    fun endedBy(area: String): List<String> = stored.ended.filterValues { it == area }.keys.toList()

    /** Whether row [area] came with another area, and no tap asks for it now. */
    @Synchronized
    fun hasEnded(area: String): Boolean = !stored.ended[area].isNullOrEmpty() && of(area) == null

    /**
     * T573c: whether row [area] came with an area and nobody has asked for it by itself since. A row of which nothing is written, as after an
     * update from a release before this file, counts as asked for by itself.
     */
    @Synchronized
    fun cameWith(area: String): Boolean = of(area)?.let { it.with != null } ?: (area in stored.ended)

    /**
     * The user cancels [area] or removes it: its tap goes, and with it those it alone brought ([brought]), in one write; one that another
     * area's tap brought too goes on with that one's grant. [only]: where its tap is still this one, or it has none still. Whether that is on the disk.
     * A row that is cancelled by itself is still one that came with an area ([cameWith]), whose next tap does not begin it again; [left]: it is on the list no more.
     */
    @Synchronized
    fun end(area: String, only: Tap? = of(area), left: Boolean = false): Boolean {
        val t = of(area)
        if (t?.atMs != only?.atMs) return true
        val rows = brought(area)
        if (t == null && area !in stored.ended && area !in stored.updating && taps.none { area in it.broughtBy }) return true
        for (x in taps) if (x === t || x.area in rows) gone[x.area] = x
        val rest = taps.filterNot { it === t || it.area in rows }
            .map { r -> if (area !in r.broughtBy) r else if (r.with == area) r.handed(r.also.last(), r.also) else r.copy(also = r.also - area) }
        val came = if (!left && cameWith(area)) mapOf(area to NOBODY) else emptyMap()
        return put(rest, stored.ended - area + came + rows.associateWith { area }, stored.updating - area - rows.toSet())
    }

    /** The area [from] has the id [to] now: its tap, with what it has spent and with those it brought, goes along. A tap that waits for [to] and none for [from]: it keeps its own grant. */
    @Synchronized
    @Throws(IOException::class)
    fun rename(from: String, to: String) {
        if (from == to) return
        val has = of(from) != null
        val stays = !has && of(to) != null
        fun name(id: String) = if (id == from) to else id
        val next = taps.filterNot { has && it.area == to }.map { t ->
            if (t.area != from && from !in t.broughtBy) t else t.copy(area = name(t.area), with = t.with?.let(::name), also = (t.also.map(::name) - listOfNotNull(t.with?.let(::name)).toSet()).distinct())
        }
        val ended = stored.ended.entries.associate { (row, area) -> name(row) to name(area) }
        val updating = stored.updating.mapTo(HashSet(), ::name)
        if (next != taps || ended != stored.ended || updating != stored.updating) write(next, ended, updating)
        used.keys.removeAll { it.first == to }
        gone -= to
        gone.remove(from)?.let { if (!stays) gone[to] = it.copy(area = to) }
        for ((k, u) in used.filterKeys { it.first == from }) { used -= k; if (!stays) used[to to k.second] = u }
    }

    /**
     * Whether one more request of [area]'s tap may go to the bounded [host] now; if so it is counted. False without a tap, with its grant
     * spent, and while the count cannot be written.
     */
    @Synchronized
    fun take(area: String, host: String): Boolean {
        if (of(area) == null) return false
        val u = used(area, host) ?: return false
        if (u.tiles >= AreaLimit.DIRECT_MAX_TILES || AreaLimit.directBytesReached(u.bytes, u.largest, inFlight)) return false
        if (!cover(area, host, u, u.tiles + 1)) return false
        u.tiles++
        return true
    }

    /** The answer to a request that [take] allowed, of [bytes]; the tap may be gone by now, and its grant still another's. */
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
    fun left(area: String, host: String): Boolean = of(area) != null && used(area, host)!!.let { it.tiles < AreaLimit.DIRECT_MAX_TILES && !AreaLimit.directBytesReached(it.bytes, it.largest, inFlight) }

    /** Whether it was the requests that spent [area]'s grant at [host]; else its bytes. */
    @Synchronized
    fun outOfTiles(area: String, host: String): Boolean = used(area, host)?.let { it.tiles >= AreaLimit.DIRECT_MAX_TILES } ?: false

    /** Of the grant that [area]'s tap spends. After a start the figure on the disk is what was used. */
    private fun used(area: String, host: String): Used? {
        val t = of(area) ?: gone[area] ?: return null
        return used.getOrPut(t.grant to host) {
            val of = (taps.filter { it.grant == t.grant } + t).map { it.spent[host] ?: Spent() }
            Used(of.maxOf { it.tiles }, of.maxOf { it.bytes }, of.maxOf { it.largest })
        }
    }

    /** Whether the file covers [tiles] requests of the grant [area]'s tap spends, the bytes used and those that may be under way; it is written where it does not, for each tap that spends it. */
    private fun cover(area: String, host: String, u: Used, tiles: Long): Boolean {
        val grant = (of(area) ?: gone[area])?.grant
        val of = taps.filter { it.grant == grant }.map { it.spent[host] ?: Spent() }
        if (of.isEmpty()) return true // nobody spends it any more
        val had = Spent(of.minOf { it.tiles }, of.minOf { it.bytes })
        if (tiles <= had.tiles && !countSaveDue(u.bytes, u.largest, inFlight, had.bytes)) return true
        val ahead = Spent(if (tiles <= had.tiles) had.tiles else minOf(tiles - 1 + TILES_AHEAD, AreaLimit.DIRECT_MAX_TILES), maxOf(had.bytes, countAhead(u.bytes, u.largest, inFlight)), u.largest)
        return try { write(taps.map { if (it.grant == grant) it.copy(spent = it.spent + (host to ahead)) else it }); true } catch (e: IOException) { false }
    }

    /** [write], and where the disk cannot take it, for this process alone. */
    private fun put(next: List<Tap>, ended: Map<String, String>, updating: Set<String>): Boolean = try { write(next, ended, updating); true } catch (e: IOException) { stored = Stored(next, ended, updating); false }

    private fun write(next: List<Tap>, ended: Map<String, String> = stored.ended, updating: Set<String> = stored.updating) {
        file.parentFile?.mkdirs()
        step(Step.WRITE, file)
        ReplaceFile.write(file, MiniJson.encode(linkedMapOf<String, Any?>("version" to VERSION, "taps" to next.map(::json)).also { if (ended.isNotEmpty()) it["ended"] = ended; if (updating.isNotEmpty()) it["updating"] = updating.sorted() })) { a, b -> step(Step.RENAME, b); ReplaceFile.atomicRename(a, b) }
        stored = Stored(next, ended, updating)
    }

    private fun json(t: Tap) = linkedMapOf<String, Any?>("area" to t.area, "at" to t.atMs, "by" to t.by.key, "spent" to t.spent.mapValues { (_, s) -> listOf(s.tiles, s.bytes, s.largest) }, "update" to t.update)
        .also { if (t.with != null) it["with"] = t.with; if (t.also.isNotEmpty()) it["also"] = t.also }

    private fun read(): Stored = try {
        if (!file.isFile) Stored(emptyList(), emptyMap()) else {
            val m = MiniJson.parseObject(file.readText())
            require((m["version"] as Number).toInt() == VERSION)
            val clock = now()
            val taps = (m["taps"] as List<*>).map { v ->
                val t = v as Map<*, *>
                val spent = (t["spent"] as Map<*, *>).entries.associate { (host, s) -> host as String to (s as List<*>).map { (it as Number).toLong() }.let { (tiles, bytes, largest) -> Spent(tiles, bytes, largest) } }
                // One dated ahead of the clock was made now: it is not to wait behind every later one.
                Tap(t["area"] as String, minOf((t["at"] as Number).toLong(), clock), By.entries.first { it.key == t["by"] }, spent, t["with"] as String?, (t["also"] as List<*>?).orEmpty().map { it as String },
                    // T625: a build before that wrote none, and its taps renewed what was old by age too: so one of these still does.
                    update = t["update"] as Boolean? ?: true)
            }.sortedBy { it.atMs }
            Stored(taps, (m["ended"] as Map<*, *>?).orEmpty().entries.associate { (row, area) -> row as String to area as String }, (m["updating"] as List<*>?).orEmpty().mapTo(HashSet()) { it as String })
        }
    } catch (e: IOException) {
        Stored(emptyList(), emptyMap())
    } catch (e: RuntimeException) {
        Stored(emptyList(), emptyMap()) // no JSON, or no taps
    }

    companion object {
        const val VERSION = 1
        const val TILES_AHEAD = 100L

        /** In the place of an area's id, which is never empty. */
        private const val NOBODY = ""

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
