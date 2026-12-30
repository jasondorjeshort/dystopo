package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.gunzip
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaRecord
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.AskReason
import io.github.jasondorjeshort.dystopo.areas.PackFile
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantDepths
import io.github.jasondorjeshort.dystopo.areas.WantIds
import io.github.jasondorjeshort.dystopo.areas.WantMigration
import io.github.jasondorjeshort.dystopo.areas.WantSet
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.areas.WantStubs
import io.github.jasondorjeshort.dystopo.areas.WantView
import io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackInfo
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import java.io.File
import kotlin.random.Random

/**
 * T444c (the want's specification, `docs/design/proposals/0079-the-want-record-specification.md`, §3, pass 2): the want store on
 * the phone, `files/areas/wants.json` ([WantStore]), and the files beside it.
 *
 * **The write order** ([save]): the originals copied aside once (`areas.json.pre-wants`, `areas2.json.pre-wants`, at the first
 * import only), then `wants.json` (a temporary file, synced, renamed), then the stubs under the old names (`areas2.json` with the
 * store's save count, then an empty `areas.json`), each the same way. A crash between any two writes leaves files the next
 * start's import reads right ([WantMigration.import]: a record the old files still hold joins its want; an orphan stub older than
 * the store is dropped; a want whose stub is missing is removed only when an old build rewrote the file).
 *
 * **The reconcile at start** ([load]): the import, run at every start over `wants.json` and the two old files with the pack files on
 * the phone (the fold: one want per pack name) and the maps `PackSet.storeOff` lists; then written in the order above. An
 * unreadable `wants.json` is kept as `wants.json.bad` and every stub adopted (`storeLost`). The copies are deleted at the first start
 * 30 days after the import ([COPIES_KEPT_MS], their file time is the import's); nothing reads them.
 *
 * [clock] is injected for tests; [step] is called before each write ([STEPS]), so a test can stop the save between any two.
 */
internal class WantFiles(val dir: File, private val clock: () -> Long = System::currentTimeMillis, private val step: (String) -> Unit = {}) {
    val store: File get() = File(dir, WantStore.FILE)
    val main: File get() = File(dir, MAIN)
    val sibling: File get() = File(dir, SIBLING)
    val bad: File get() = File(dir, WantStore.FILE + BAD_SUFFIX)
    fun copyOf(f: File): File = File(dir, f.name + COPY_SUFFIX)

    /** What the last [load] did. */
    class Loaded(val store: WantStore, val counters: WantMigration.Counters, val first: Boolean, val copied: List<String>, val copiesDeleted: List<String>, val ms: Long)

    /** The texts last written, by file name: a save writes only what changed. */
    private val written = HashMap<String, String>()

    /** Saves since this object was made, the last and the longest one's milliseconds (`GET /wants`). */
    var saves = 0
        private set
    var lastSaveMs = 0L
        private set
    var maxSaveMs = 0L
        private set

    /** T444c's fixture (`POST /wants/fixture/unreadable?lose=1`): no more saves in this process, so the store it broke stays broken. */
    @Volatile var frozen = false

    /**
     * The import at start (above): reads the three files, imports them with [packFiles] and [storedOff], copies the originals aside
     * at the first import, keeps an unreadable store as `wants.json.bad`, deletes the copies past their 30 days, and saves.
     */
    fun load(packFiles: List<PackFile>, storedOff: Set<String>, random: Random): Loaded {
        val t0 = System.nanoTime()
        dir.mkdirs()
        val wantsText = read(store)
        val first = wantsText == null
        val r = WantMigration.import(wantsText, read(main), read(sibling), random, packFiles, storedOff)
        val copied = ArrayList<String>()
        if (first) for (f in listOf(main, sibling)) {
            val copy = copyOf(f)
            if (f.isFile && !copy.exists()) { // once: a crash after the copy and before the store copies nothing again
                step(STEP_COPY)
                f.copyTo(copy)
                copy.setLastModified(clock())
                copied += copy.name
            }
        }
        if (r.counters.storeLost) {
            // T592: a stop after this and before the save leaves no store, and the next start adopts the stubs as this one does.
            runCatching { ReplaceFile.replace(store, bad) }.onFailure { store.copyTo(bad, overwrite = true) }
        }
        val deleted = expireCopies()
        save(r.store)
        return Loaded(r.store, r.counters, first, copied, deleted, (System.nanoTime() - t0) / 1_000_000)
    }

    /** Deletes each copy 30 days after the import (its file time); the names deleted. */
    fun expireCopies(): List<String> = listOf(main, sibling).map { copyOf(it) }.filter { it.isFile && clock() - it.lastModified() >= COPIES_KEPT_MS && it.delete() }.map { it.name }

    /** The copies left, with their age and the time they go (`GET /wants`). */
    fun copiesJson(): List<Map<String, Any?>> = listOf(main, sibling).map { copyOf(it) }.filter { it.isFile }.map {
        linkedMapOf("name" to it.name, "bytes" to it.length(), "importedAt" to it.lastModified(), "deleteAt" to it.lastModified() + COPIES_KEPT_MS)
    }

    /** [s] written in the order above: the store, then the stubs. */
    fun save(s: WantStore) {
        if (frozen) return
        val t0 = System.nanoTime()
        write(store, s.encode(), STEP_STORE)
        write(sibling, WantStubs.siblingText(s) { WantBook.stubMaps(it) }, STEP_STUBS) // T443c: one stub per version map
        write(main, WantStubs.mainText(), STEP_MAIN)
        val ms = (System.nanoTime() - t0) / 1_000_000
        saves++
        lastSaveMs = ms
        maxSaveMs = maxOf(maxSaveMs, ms)
    }

    /** The store broken on purpose (the fixture): its text cut in half, and no save after it in this process ([frozen]). */
    fun breakStore() {
        val text = read(store) ?: WantStore().encode()
        frozen = true
        store.writeText(text.substring(0, text.length / 2))
    }

    private fun write(f: File, text: String, stepName: String) {
        if (written[f.name] == text && f.isFile) return
        step(stepName)
        ReplaceFile.write(f, text) // T592: the old text or the new one, whole
        written[f.name] = text
    }

    private fun read(f: File): String? = runCatching { f.takeIf { it.isFile }?.readText() }.getOrNull()

    companion object {
        const val MAIN = "areas.json"
        const val SIBLING = "areas2.json"
        const val COPY_SUFFIX = ".pre-wants"
        const val BAD_SUFFIX = ".bad"
        const val TMP_SUFFIX = ReplaceFile.TMP_SUFFIX
        const val COPIES_KEPT_MS = 30L * 24 * 3600 * 1000
        const val STEP_COPY = "copy"
        const val STEP_STORE = "store"
        const val STEP_STUBS = "stubs"
        const val STEP_MAIN = "main"

        /** The writes in their order, each a point a crash can fall before. */
        val STEPS = listOf(STEP_COPY, STEP_STORE, STEP_STUBS, STEP_MAIN)

        /**
         * T587: the box a map file's header gives, as an area can have it; null where that is none (a header that leaves it out). A file of the whole world
         * says 85.0511 degrees, past [AreaOfInterest.MAX_LAT]: written into the store as it was, it failed the import, and with it the whole list, at each start.
         */
        fun boxOfFile(b: PackBounds): AreaShape.Box? {
            val lat = AreaOfInterest.MAX_LAT
            return AreaShape.Box(b.minLon.coerceIn(-180.0, 180.0), b.minLat.coerceIn(-lat, lat), b.maxLon.coerceIn(-180.0, 180.0), b.maxLat.coerceIn(-lat, lat))
                .takeIf { it.west < it.east && it.south < it.north }
        }

        /** A pack on the phone as the import's fold reads it: its box and its archives' zooms, the newest file's time; null without a box. */
        fun packFileOf(info: PackInfo, mtime: Long): PackFile? {
            val b = info.bounds?.let(::boxOfFile)?.let { PackBounds(it.west, it.south, it.east, it.north) } ?: return null
            return PackFile(info.name, b, WantDepths(info.dem?.maxZoom, info.vector?.minZoom, info.vector?.maxZoom), mtime)
        }

        /** The pack files in [roots] with their headers read (the import at start runs before `PackManager` is built). */
        fun packFilesIn(roots: List<File>): List<PackFile> = PackSet.catalog(roots).mapNotNull { set ->
            fun info(f: File?): PackArchiveInfo? = f?.let { file ->
                runCatching { FileRangeSource(file).use { src -> PackArchiveInfo.read(file.name, file.length(), PmtilesReader.open(src, mapOf(Compression.GZIP to gunzip))) } }.getOrNull()
            }
            packFileOf(PackInfo(set.name, info(set.dem), info(set.vector)), set.files.maxOfOrNull { it.lastModified() } ?: 0L)
        }
    }
}

/** T587: the list [all] with [r] in the place of every record of the map file [pack], with the trip that asked for the newest; one this app cannot read stays. Pure, tested. */
internal fun withPackAs(all: List<Areas.Record>, pack: String, r: Areas.Record): List<Areas.Record> {
    val (old, rest) = all.partition { it.pack == pack && it.opaque == null }
    return rest.filter { it.id != r.id } + r.copy(tripId = old.maxByOrNull { it.createdAt }?.tripId ?: rest.firstOrNull { it.id == r.id }?.tripId)
}

/** T573a: puts what [book] has on the disk ([save]); a save that failed is made up for by the next one, whether or not that changes anything. */
internal class WantSaves(private val book: WantBook, private val save: (WantStore) -> Unit) {
    private var onDisk: WantStore? = null

    /** The store as it is on the disk now was read or written by somebody else. */
    fun isSaved() { onDisk = book.store }

    /** The [records] into the store and onto the disk. */
    fun write(records: Collection<Areas.Record>) {
        book.sync(records)
        write()
    }

    /** T573a: the book is again what it was ([WantBook.back]); a save between the two may be on the disk, so the next one writes, whatever it brings. */
    fun back(to: WantBook.State) {
        book.back(to)
        onDisk = null
    }

    /** The store as it is. */
    fun write() {
        val s = book.store
        if (s === onDisk) return
        save(s)
        onDisk = s
    }
}

/**
 * T444c (spec §7, the two-way view on the phone): the wants behind `Areas`' records. [records] is the area-shaped view of the
 * store (`WantView.toRecord`, one record per want with one; of two pack wants with one content id the newer), as `Areas` keeps
 * it; [sync] writes `Areas`' records back into the store through `WantView.fromRecord`, so every caller of `Areas.put`,
 * `Areas.update` and `Areas.remove` reaches the store unedited:
 * - a record is matched to its want by the local id it was shown under (so a re-key by `Areas.rekey` is an edit of the same
 *   want, with `holding` while a raise waits), else by its content id or the pack it names; a new record makes a new want
 *   with the asks `WantView.asksOf` gives (a trip's, a roads row's, a view's, otherwise the user's);
 * - a record that is gone takes its want with it (a Remove until pass 4); a want the view never shows (a pack found by its
 *   file, the older of two pack wants with one content id) is kept;
 * - an opaque want (a newer build's) is written back unchanged whatever its record says.
 * The wants are kept in the store's order, new ones at the end. A record instance synced before maps to the same want without
 * being read again ([memo]), so a save costs what changed.
 */
internal class WantBook(private val random: Random = Random.Default) {
    var store: WantStore = WantStore()
        private set

    /** Each record id shown ([records]) to its want's local id. */
    private val localOf = HashMap<String, String>()

    /** Each record instance shown or synced to the want it is. */
    private var memo = java.util.IdentityHashMap<Areas.Record, Want>()

    /** The store [s], and its area-shaped view (the records, in the store's order). */
    fun adopt(s: WantStore): List<Areas.Record> {
        store = s
        localOf.clear()
        memo = java.util.IdentityHashMap()
        val out = ArrayList<Areas.Record>()
        for ((w, ar) in view(s.wants)) {
            val rec = runCatching { recordOf(ar) }.getOrNull() ?: continue
            localOf[rec.id] = w.id
            memo[rec] = w
            out += rec
        }
        return out
    }

    /** T573a: the book at one moment. */
    class State internal constructor(internal val store: WantStore, internal val localOf: Map<String, String>, internal val memo: java.util.IdentityHashMap<Areas.Record, Want>)

    fun state() = State(store, HashMap(localOf), memo) // [sync] makes a new memo and leaves this one

    /** As it was at [to]: each want has its own id and asks again, which a record alone does not say. */
    fun back(to: State) {
        store = to.store
        localOf.clear()
        localOf.putAll(to.localOf)
        memo = to.memo
    }

    /** The local id of the want record [recordId] shows, or null. */
    fun localIdOf(recordId: String): String? = localOf[recordId]

    /** A re-key ([Areas.rekey]): the record of [old] is shown as [new] now, the same want. */
    fun rekeyed(old: String, new: String) {
        localOf.remove(old)?.let { localOf[new] = it }
    }

    /** `Areas`' [records] written into the store (above); returns whether the store changed (its save count then one more). */
    fun sync(records: Collection<Areas.Record>): Boolean {
        val byLocal = store.wants.associateBy { it.id }
        val shownBefore = localOf.values.toHashSet()
        val set = WantSet(store.wants)
        val next = LinkedHashMap<String, Want>()
        val newLocal = HashMap<String, String>()
        val newMemo = java.util.IdentityHashMap<Areas.Record, Want>()
        fun newId(): String = WantIds.next(random) { id -> id in byLocal || id in next }
        for (r in records) {
            val prev = localOf[r.id]?.let { byLocal[it] }?.takeIf { it.id !in next }
            val w = when {
                prev != null && memo[r] === prev -> prev
                prev != null && prev.opaque != null -> prev
                else -> {
                    val ar = areaRecordOf(r)
                    val existing = prev ?: (if (ar.opaque == null && ar.pack != null) set.byPack(ar.pack!!) else set.byContent(ar.id))?.takeIf { it.id !in next }
                    var x = WantView.fromRecord(ar, existing, ::newId)
                    // The record is the truth for a raise: none written, none held. T575: nor a shape: what an edited area holds of the new one its blocks say.
                    if (ar.opaque == null && ar.raise == null) x.holding?.let { h -> if (h.shape == x.shape || x.contentId == ar.id) x = x.completed() }
                    x
                }
            }
            next[w.id] = w
            newLocal[r.id] = w.id
            newMemo[r] = w
        }
        val out = ArrayList<Want>(store.wants.size + 1)
        for (w in store.wants) {
            val n = next[w.id]
            when {
                n != null -> out += n
                w.id in shownBefore -> Unit // its record went: removed with it
                else -> out += w // never shown as a record (a pack found by its file, an older pack want): kept
            }
        }
        for (w in next.values) if (w.id !in byLocal) out += w
        localOf.clear()
        localOf.putAll(newLocal)
        memo = newMemo
        if (out == store.wants) return false
        store = store.copy(wants = out, saveCount = store.saveCount + 1)
        return true
    }

    /**
     * T573c: the trips [ended] ask for the area [id] no more: [records] without it, and their asks off its want. Its record names one of the
     * trips that are left, or none. Null, and nothing changed, where nobody else asks for the area: then it goes whole.
     */
    fun endTrips(records: List<Areas.Record>, id: String, ended: Set<String>): List<Areas.Record>? {
        val r = records.firstOrNull { it.id == id } ?: return null
        val w = localOf[id]?.let { local -> store.wants.firstOrNull { it.id == local } }?.takeIf { it.opaque == null && it.record == null } ?: return null
        val left = w.asks.filterNot { it.reason == AskReason.TRIP && it.tripId in ended }
        if (left.isEmpty()) return null
        if (left.size == w.asks.size) return records
        val n = w.copy(asks = left)
        store = store.copy(wants = store.wants.map { if (it === w) n else it }, saveCount = store.saveCount + 1)
        return records.map { if (it === r) r.copy(tripId = n.tripId) else it } // not in [memo]: what else it says may not be in the store yet
    }

    /**
     * Spec §5's reconcile: [files] are the pack files on the phone now; a file without a want gets its own (off when [storedOff]
     * lists it), and a pack's want found by its file (no record, no area) whose file is gone goes. Returns whether it changed.
     */
    fun reconcilePacks(files: List<PackFile>, storedOff: Set<String>): Boolean {
        val names = files.map { it.name }.toSet()
        var set = WantSet(store.wants.filterNot { w -> w.pack != null && w.area == null && w.record == null && w.opaque == null && w.pack !in names })
        val missing = files.filter { set.byPack(it.name) == null }
        if (missing.isEmpty() && set.wants.size == store.wants.size) return false
        if (missing.isNotEmpty()) set = WantMigration.fold(set, emptyMap(), missing, storedOff, WantMigration.Counters(), { set.newId(random) })
        store = store.copy(wants = set.wants, saveCount = store.saveCount + 1)
        return true
    }

    /**
     * T587: the wants of the map file [pack] are the one of the area shown as [recordId], whose record names [mount]: the newest, with what all of them were asked
     * for, on. The record itself is written by the [sync] that follows. One that this app cannot read is kept as it is.
     */
    fun packBecomes(pack: String, recordId: String, mount: String) {
        val of = store.wants.filter { it.pack == pack && it.opaque == null && it.record == null }
        val newest = of.maxByOrNull { it.createdAt } ?: return
        val had = store.wants.firstOrNull { it.pack == mount } // recorded before
        val n = (had ?: newest).let { w -> w.copy(pack = mount, asks = (listOf(newest) + of + w).flatMap { it.asks }.distinct(), flags = w.flags.copy(off = false)) }
        localOf.entries.removeAll { e -> of.any { it.id == e.value } }
        localOf[recordId] = n.id
        store = store.copy(wants = store.wants.mapNotNull { w -> if (w.id == n.id) n else w.takeIf { of.none { o -> o === w } } }, saveCount = store.saveCount + 1)
    }

    /** T342 on a pack's want found by its file (no record shows it): its `off` flag; whether it changed. */
    fun setFileOnlyOff(pack: String, off: Boolean): Boolean {
        var changed = false
        val out = store.wants.map { w ->
            if (w.pack == pack && w.area == null && w.record == null && w.opaque == null && w.flags.off != off) { changed = true; w.copy(flags = w.flags.copy(off = off)) } else w
        }
        if (changed) store = store.copy(wants = out, saveCount = store.saveCount + 1)
        return changed
    }

    /** The maps whose want is off (`PackSet.storeOff` lists each, so a downgraded build keeps it off). */
    fun offPacks(): Set<String> = offPacksOf(store)

    companion object {
        /** Spec §7's view as pairs: one record per want that has one; of two pack wants with one content id, the newer. */
        fun view(wants: List<Want>): List<Pair<Want, AreaRecord>> {
            val shown = wants.mapNotNull { w -> WantView.toRecord(w)?.let { w to it } }
            val newestPack = HashMap<String, Want>()
            for ((w, r) in shown) if (w.pack != null) {
                val had = newestPack[r.id]
                if (had == null || w.createdAt > had.createdAt) newestPack[r.id] = w
            }
            return shown.filter { (w, r) -> w.pack == null || newestPack[r.id] === w }
        }

        /**
         * The app's record of [ar] (through the JSON both write, so every field the app reads comes back as it reads it); T572a: with
         * the keys the shared record has no name for (`blocksOnly`), which the want's `progress` carries.
         */
        fun recordOf(ar: AreaRecord): Areas.Record = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(ar.extra + ar.json())))

        /** The pure record of the app's [r], the same way. */
        fun areaRecordOf(r: Areas.Record): AreaRecord = AreaRecord.parse(MiniJson.parseObject(MiniJson.encode(r.json())))

        /**
         * T443c (spec §3, "a want holding two versions of one name writes one stub per version map"): [w]'s stubs' version maps:
         * with a per-cell summary holding a name at two versions or more, one map per version (`CellVersionSummary.versionMaps`: the
         * first each name's oldest, the record's `versions`; the next the newer ones), each over the want's own `versions` for the
         * sources the summary does not name; otherwise the want's `versions` alone. T573a: an app before the blocks wrote the summary; once
         * its older version is not the want's own any more the area was renewed since, and it says nothing.
         */
        fun stubMaps(w: Want): List<Map<String, Map<String, String>>> {
            val summary = io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.parse(w.progress[io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY])
            if (summary == null || summary.sources.values.none { names -> names.values.any { it.size > 1 } }) return listOf(w.versions)
            val base = w.versions
            if (summary.sources.any { (src, names) -> names.any { (name, held) -> held.size > 1 && held.first().version != base[src]?.get(name) } }) return listOf(base)
            return summary.versionMaps().map { m -> (base.keys + m.keys).associateWith { src -> base[src].orEmpty() + m[src].orEmpty() } }
        }

        /** The maps whose want in [s] is off. */
        fun offPacksOf(s: WantStore): Set<String> = s.wants.filter { it.flags.off && it.pack != null && it.opaque == null }.mapNotNull { it.pack }.toSet()

        /** One want as `GET /wants` lists it. */
        fun wantJson(w: Want, recordId: String?): Map<String, Any?> = linkedMapOf<String, Any?>(
            "id" to w.id, "name" to w.name, "contentId" to w.contentId, "recordId" to recordId, "pack" to w.pack,
            "kind" to when {
                w.opaque != null -> "opaque"
                w.record != null -> if (w.record!!.containsKey(WantStubs.STUB)) "stub" else "record"
                w.pack != null && w.area == null -> "pack-file"
                w.pack != null -> "pack"
                else -> "area"
            },
            "asks" to w.asks.filter { it.reason.stored }.map(Ask::json), "heading" to w.heading?.name?.lowercase(), "flags" to w.flags.json(),
            "state" to (w.progress["state"] ?: w.record?.get("state")), "bounds" to w.bounds.toList(), "maxZoom" to w.maxZoom,
            "stubs" to WantStubs.of(w, stubMaps(w)).size, "holding" to (w.holding != null), "opaque" to w.opaque?.reason, // T443c: per version map
        )
    }
}
