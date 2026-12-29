package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRelease
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.ReleaseAct
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.IOException

/** T573a: the area list as [ReleaseLog] needs it; [L] is one state of it, never changed in place. Every call is made under [lock]. */
internal interface ReleaseList<L : Any> {
    /** What the list is read, changed and saved under. */
    val lock: Any

    /** The list now; null while it cannot be read in whole. */
    fun list(): L?

    /**
     * Makes [list] the one in memory. [beside]: the list on the disk, while it is not known whether [list] gets there: until the next call what either
     * of the two wants is kept.
     */
    fun put(list: L, beside: L? = null)

    fun has(list: L, record: String): Boolean

    /** The count the next [save] writes. */
    val nextCount: Long

    /** Writes the list in memory. Thrown out of it: not known whether the disk has the old one or the new. */
    @Throws(IOException::class)
    fun save()

    /** The list as this process read it or last saved it whole; null while it cannot be read. */
    fun saved(): Saved?

    /** The bytes the last save wrote. */
    val saveBytes: Long

    /** What every area of [list] wants, and what [record] of it wants alone. */
    fun wanted(list: L): BlockSet
    fun wanted(list: L, record: String): BlockSet

    /** T575: the blocks that [record] of [before] asks for and no area of [after] does, where its shape was changed or it left the list ([WantedBlocks.outgrown]). */
    fun outgrown(before: L, after: L, record: String): BlockSet = BlockSet.EMPTY

    class Saved(val ids: Set<String>, val count: Long)
}

/**
 * T573a (ADR 0089 item 7): what an act of the user's, or an end of the app's own, lets go: written down before anything is deleted,
 * so that a kill at any moment ends as the act did or as if it had never been.
 *
 * **An act** ([act]), under the list's lock: 1. the entry, a small file in [dir]; 2. the list changed and saved; 3. the loop woken. The
 * entry names only blocks that the changed area itself wanted. It names the `record` the area had before (a changed shape or detail
 * gives it another) and the count the list's save will have, for the count alone cannot say that the act happened: each start of the app
 * adds one too.
 *
 * **Void** is an entry whose record is on the list as saved, or whose count the list never reached (an older one was put back): dropped,
 * never run. One that cannot be read deletes nothing and is dropped too: its blocks show as unused.
 *
 * **When the save fails** the list in memory is put back and the user is told, and the entry stays: a save is several files, and the
 * first may be on the disk. It does nothing until the list has been saved again; then its record is on it, and it is void. Should the
 * process end before that, the next start finds on the disk which of the two it was. Another act of the same area drops it first: by that one the
 * area may get another id, and the entry would run although its own act never happened.
 *
 * **A full phone.** A spare file lies in [dir], as large as an act needs. A write that finds no room is tried again without it, then once
 * more after [evict] has dropped tiles that were only looked at; then the act fails with nothing changed. Until the list is saved what its old state
 * wants is kept beside what the new one does ([ReleaseList.put]), so that no tile of the area makes that room.
 *
 * [work] carries the entries out. Who acts for a row that says how far it is does that himself: his act is made `byCaller`, wakes nobody, and [work]
 * leaves its entry alone until he is through ([finish], [giveBack]). [step] is called before each write, rename and delete, for the tests.
 */
internal class ReleaseLog<L : Any>(
    private val dir: File,
    private val list: ReleaseList<L>,
    private val wake: () -> Unit = {},
    private val evict: (bytes: Long) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val step: (Step, File) -> Unit = { _, _ -> },
) {
    enum class Step { ENTRY, ENTRY_RENAME, LIST, DROP, SPARE, SPARE_DROP }

    /** Said in the file only; nothing is decided by it. */
    enum class Kind(val key: String) { REMOVE("remove"), SHAPE("shape"), DETAIL("detail"), STORAGE("storage"), TRIP("trip"), AHEAD("ahead"), VIEW("view"), FILE("file") }

    /** [record]: the area's id before the act; null when no area changed. [owner]: the area of an unpacked file that goes with all it brought. */
    class Entry(val name: String, val kind: String, val at: Long, val generation: Long, val record: String?, val blocks: BlockSet, val owner: String?) {
        fun json(): Map<String, Any?> = linkedMapOf("version" to VERSION, "kind" to kind, "at" to at, "generation" to generation, "record" to record, "owner" to owner, "blocks" to blocks.json())
    }

    sealed class Outcome {
        /** [entry] is null when nothing was let go. */
        class Done(val entry: Entry?) : Outcome()

        /** Nothing changed. */
        class Failed(val why: IOException) : Outcome()

        /** The list cannot be read: no act. */
        data object Unreadable : Outcome()
    }

    private enum class Standing { OPEN, VOID, WAITS }

    /** The open entries, oldest first. Guarded by itself; the list's lock is never taken under it. */
    private val entries = LinkedHashMap<String, Entry>()

    /** Entries whose list may or may not have been saved, and those that the act's caller carries out. */
    private val unsure = HashSet<String>()
    private val taken = HashSet<String>()
    private val spareFile = File(dir, SPARE)

    init {
        dir.mkdirs()
        for (f in dir.listFiles().orEmpty().sortedBy { it.name }) when {
            f.name.endsWith(ReplaceFile.TMP_SUFFIX) -> f.delete() // a write that did not end
            f.name.endsWith(SUFFIX) -> parse(f)?.let { entries[f.name] = it } ?: f.delete()
        }
    }

    /** Those that no caller has taken on himself. */
    val waiting: List<Entry> get() = synchronized(entries) { entries.values.filter { it.name !in taken } }

    val open: List<Entry> get() = synchronized(entries) { entries.values.toList() }

    /**
     * [change] made to the list, and what [record] lets go by it written down. [owner] and [files] are given where a file's area goes:
     * the blocks its files hold, made from them at the act. [done]: after the save, before
     * anyone else can read the list. An act that fails puts the very list back that it was given, by which the list's owner takes back what [change]
     * did beside it. So does one out of which something is thrown before the save; after it the act stands. His caller has no entry then: it is [work]'s.
     */
    fun act(kind: Kind, record: String, owner: String? = null, files: BlockSet? = null, byCaller: Boolean = false, done: () -> Unit = {}, change: (L) -> L): Outcome {
        val out = synchronized(list.lock) {
            val before = list.list() ?: return Outcome.Unreadable
            for (e in open) if (e.record != null && synchronized(entries) { e.name in unsure } && list.has(before, e.record)) drop(e)
            var made: Entry? = null
            var saved = false
            fun undo() {
                made?.let { e -> synchronized(entries) { taken -= e.name; if (e.name in entries) unsure += e.name } }
                list.put(before)
            }
            try {
                val after = change(before)
                val gone = files ?: list.letsGo(before, after, record, kind)
                made = if (gone.isEmpty && owner == null) null else entry(kind, list.nextCount, record, gone, owner)
                made?.let { write(it, byCaller) }?.let { undo(); return Outcome.Failed(it) }
                list.put(after, before)
                roomy { step(Step.LIST, dir); list.save() }?.let { undo(); return Outcome.Failed(it) }
                saved = true
                if (after !== before) list.put(after)
                done()
                Outcome.Done(made)
            } catch (t: Throwable) {
                if (saved) made?.let(::giveBack) else runCatching { undo() }.onFailure(t::addSuppressed)
                throw t
            }
        }
        if (!byCaller) wake()
        return out
    }

    /** Storage's Remove: [blocks], exactly what its confirmation counted. No area changes, and what one wants by then stays. T585: [owner], a file's area that has left the list, with its trunk files. */
    fun release(kind: Kind, blocks: BlockSet, byCaller: Boolean = false, owner: String? = null): Outcome {
        val entry = synchronized(list.lock) {
            val saved = list.saved() ?: return Outcome.Unreadable
            if (blocks.isEmpty && owner == null) return Outcome.Done(null)
            entry(kind, saved.count, null, blocks, owner).also { e -> write(e, byCaller)?.let { return Outcome.Failed(it) } }
        }
        if (!byCaller) wake()
        return Outcome.Done(entry)
    }

    /**
     * Goes on with the open entries: [free] deletes what one names, as far as it may, and says whether nothing is left of it. One it could
     * not finish stays for the next call, or the next start. Whether none is open now.
     */
    fun work(free: (Entry) -> Boolean): Boolean {
        for (e in waiting) carry(e, free)
        spare()
        return open.isEmpty()
    }

    /** As [work], by the caller of the act that wrote [e]. What he leaves of it, or throws at, is [work]'s from then on. */
    fun finish(e: Entry, free: (Entry) -> Boolean) {
        try { carry(e, free) } finally { synchronized(entries) { taken -= e.name } }
        spare()
    }

    /** The act's caller is through with [e], whatever came of it: what is left of it is [work]'s, which is woken for it. */
    fun giveBack(e: Entry) {
        if (synchronized(entries) { taken -= e.name; e.name in entries }) wake()
    }

    private fun carry(e: Entry, free: (Entry) -> Boolean) {
        val standing = synchronized(list.lock) { standingOf(e) }
        if (standing == Standing.VOID || standing == Standing.OPEN && free(e)) drop(e)
    }

    private fun standingOf(e: Entry): Standing {
        val saved = list.saved() ?: return Standing.WAITS
        return when {
            saved.count < e.generation -> if (synchronized(entries) { e.name in unsure }) Standing.WAITS else Standing.VOID
            e.record != null && e.record in saved.ids -> Standing.VOID
            else -> Standing.OPEN
        }
    }

    private fun entry(kind: Kind, generation: Long, record: String?, blocks: BlockSet, owner: String?): Entry {
        val name = generateSequence(0) { it + 1 }.map { "%012d-%d%s".format(java.util.Locale.ROOT, generation, it, SUFFIX) }.first { !File(dir, it).exists() }
        return Entry(name, kind.key, now(), generation, record, blocks, owner)
    }

    /** Why [e] could not be written; null when it is on the disk. */
    private fun write(e: Entry, byCaller: Boolean): IOException? {
        val file = File(dir, e.name)
        val failed = roomy {
            dir.mkdirs()
            step(Step.ENTRY, file)
            ReplaceFile.write(file, MiniJson.encode(e.json()), rename = { a, b -> step(Step.ENTRY_RENAME, b); ReplaceFile.atomicRename(a, b) })
        }
        if (failed == null) synchronized(entries) { entries[e.name] = e; if (byCaller) taken += e.name } else File(dir, e.name + ReplaceFile.TMP_SUFFIX).delete()
        return failed
    }

    private fun drop(e: Entry) {
        val file = File(dir, e.name)
        step(Step.DROP, file)
        file.delete() // one that stays finds nothing to do at the next start
        synchronized(entries) { entries -= e.name; unsure -= e.name; taken -= e.name }
    }

    /** [write], and once more for each way to make room. */
    private fun roomy(write: () -> Unit): IOException? {
        fun tried(): IOException? = try { write(); null } catch (e: IOException) { e }
        var failed = tried() ?: return null
        if (isFull(failed) && spareFile.exists()) {
            step(Step.SPARE_DROP, spareFile)
            spareFile.delete()
            failed = tried() ?: return null
        }
        if (!isFull(failed)) return failed
        evict(spareBytes())
        return tried()
    }

    private fun spareBytes() = maxOf(LEAST_SPARE, 3 * list.saveBytes + LEAST_SPARE / 4)

    /** Makes the spare file where there is none, or it has become too small; a phone too full for it goes without. */
    fun spare() {
        val size = spareBytes()
        if (spareFile.length() >= size || dir.usableSpace < size) return
        try {
            step(Step.SPARE, spareFile)
            // Written and not only made long: a file system gives no room to bytes that never were.
            spareFile.outputStream().use { o ->
                val part = ByteArray(1 shl 16) { 0x5A }
                for (at in 0 until size step part.size.toLong()) o.write(part, 0, minOf(size - at, part.size.toLong()).toInt())
            }
        } catch (e: IOException) {
            spareFile.delete()
        }
    }

    private fun parse(f: File): Entry? = try {
        val m = MiniJson.parseObject(f.readText())
        fun long(key: String) = (m[key] as Number).toLong()
        val blocks = (m["blocks"] as? Map<*, *>)?.let { BlockSet.parse(it) }
        if (long("version") != VERSION.toLong() || blocks == null) null
        else Entry(f.name, m["kind"] as String, long("at"), long("generation"), m["record"] as String?, blocks, m["owner"] as String?)
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null // no JSON, or not an entry's
    }

    companion object {
        const val VERSION = 1
        const val SUFFIX = ".json"
        const val SPARE = "spare"
        const val LEAST_SPARE = 1L shl 20

        /** Whether [e] says the disk is full, in the words of Android and of the systems the tests run on. */
        fun isFull(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any { c ->
            c.message?.let { m -> FULL.any { m.contains(it, ignoreCase = true) } } == true
        }

        private val FULL = listOf("ENOSPC", "No space left", "not enough space")
    }
}

/**
 * T573a: deletes or cuts in [store] what [e] names and no area wants now ([freeBlocks]), and with a file's area its trunk files, each whole and
 * only once no other area wants a tile that lies in it and (T585) in no other file; whether nothing is left of it. What another area still wants of the file, its trunk or a
 * block, keeps the entry open: it goes in the run after nobody wants it any more. [onChunk] hears the blocks' tiles. [plan] is made from the list as it is at each call, its generation the count of the list's last save.
 */
internal fun freeNamed(store: BlockStore, e: ReleaseLog.Entry, plan: () -> BlockPlan, lock: Any, onChunk: (deleted: Int, total: Int) -> Unit = { _, _ -> }): Boolean {
    val release = BlockRelease(e.generation, e.blocks)
    freeBlocks(store, release, plan, lock, onChunk = onChunk, owner = e.owner)
    val owner = e.owner
    fun trunks() = if (owner == null) emptyList() else store.all().filter { it.isTrunkFile && it.meta.owner == owner }
    if (owner != null && trunks().isNotEmpty()) synchronized(lock) {
        val now = plan()
        val wanted = now.wanted
        if (wanted != null && now.generation >= e.generation && now.ownWanted(owner) == null) {
            val used = wanted.walk().filter { (k, _) -> k.isTrunk }.map { (k, _) -> store.copies(k) }
                .filter { all -> all.none { !it.staged && it.copy.depth != null && !(it.inTrunkFile && it.meta.owner == owner) } } // T585: after "Update from" the new area has its own
                .flatten().filter { it.inTrunkFile }.mapTo(HashSet()) { it.id.substringBeforeLast('#') }
            store.delete(trunks().map { it.id } - used)
        }
    }
    val now = plan()
    return trunks().isEmpty() && store.all().none { h -> isFreed(h, owner) && e.blocks.shallowest(h.key) != null && (owner != null && h.meta.owner == owner || isLeft(store, h, now.act(release, h.key, h.copy))) }
}

// T575
/**
 * What an act of [kind] that makes [after] of the list [before] lets go by its [record]: what that alone wanted and wants no more. The act and the
 * figure shown before it ([freedBytes]) both go by this. [ReleaseList.wanted] is what an area wants at most, whole cells, and the new shape's cells
 * reach over the blocks beside it: a changed shape lets go of those it asks for no more as well ([ReleaseList.outgrown]), else they stay for nobody.
 * T576: a removed area and an ended trip's corridor do the same beside a neighbour.
 */
internal fun <L : Any> ReleaseList<L>.letsGo(before: L, after: L, record: String, kind: ReleaseLog.Kind): BlockSet =
    wanted(before).minus(wanted(after)).intersect(wanted(before, record)).let { if (kind in OUTGROWS) it.plus(outgrown(before, after, record)) else it }

private val OUTGROWS = setOf(ReleaseLog.Kind.SHAPE, ReleaseLog.Kind.REMOVE, ReleaseLog.Kind.TRIP) // T576
// end T575
