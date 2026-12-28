package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.NotEnoughSpaceException
import io.github.jasondorjeshort.dystopo.app.blocks.StoredArchive
import io.github.jasondorjeshort.dystopo.app.blocks.UnpackBusyException
import io.github.jasondorjeshort.dystopo.app.blocks.Unpacker
import io.github.jasondorjeshort.dystopo.app.packIdentity
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackRefusedException
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * T585 (ADR 0089 items 6 to 8): the areas made from files the user opened. Each has a folder in [dir] with the copies of its files, the routing graph
 * that came along, and [NOTE], this class's record of them; the area list has its record, whose `pack` is [Area.mount], a name no pack can have
 * ([isMount]): so an older app asks no source for it, and says that it is not on the phone.
 *
 * **The way of a copy.** Copied and checked ([add]); recorded here, then in the area list; drawn from the copy ([mounts]); unpacked into the store as
 * the area's own dataset; the first account complete: drawn from the store; at a **later start** the copy hashed again, a second account made, and only
 * then the copy deleted ([step]). The user's own file is never touched.
 *
 * **The copy stays** whenever anything is not as it should be: the area list not read whole or without the area, another hash, a tile that cannot be
 * read, no space, a write that failed. [Archive.stays] says why. A kill anywhere leaves a state from which [work] goes on.
 *
 * Everything that changes the files runs under [working], one at a time. Not on the UI thread.
 */
class FileAreas(
    private val dir: File,
    private val store: BlockStore,
    private val host: Host,
    /** This start of the app; another one is a later one. */
    private val start: String = UUID.randomUUID().toString(),
    free: () -> Long = { generateSequence(dir.absoluteFile) { it.parentFile }.first { it.exists() }.usableSpace },
    private val now: () -> Long = System::currentTimeMillis,
    /** Waits while the work may not go on; called between tiles. */
    private val pace: () -> Unit = {},
    /** Called before each write, rename and delete, for the tests. */
    private val at: (Step, File) -> Unit = { _, _ -> },
) {
    enum class Step { MOVE, NOTE, UNPACK, SECOND, DELETE }

    /** What the class needs of the app. */
    interface Host {
        /** The areas on the list as it was last saved; null while it cannot be read whole. */
        fun areas(): Set<String>?

        /** Puts [a]'s record on the list; whether the disk took it. */
        fun record(a: Area): Boolean

        /** The files are read elsewhere now, or no more: opens the maps again. */
        fun reopen()

        /** Whether the area [id] that takes the place of a file's is whole. */
        fun isWhole(id: String): Boolean

        /** Writes down that the blocks [files] and the trunk files of [owner], which is on the list no more, go; false where it could not. */
        fun release(owner: String, files: BlockSet): Boolean
        fun told(line: String)
    }

    /** One made account: complete, of an archive with [dataset], in the app's [start]. */
    data class Account(val dataset: String, val start: String, val at: Long) {
        fun json() = linkedMapOf("dataset" to dataset, "start" to start, "at" to at)
    }

    /** Why a copy stays, for the row. */
    enum class Stays(val key: String) {
        SPACE("space"), CHANGED("changed"), REFUSED("refused"), DAMAGED("damaged"), FAILED("failed"), MISSING("missing");
    }

    /**
     * One file of an area. [copy]: its name in the area's folder, or a whole path (a pack, T587). [bytes] and [modified] are the copy's when it was
     * hashed to [dataset]. [identity] is [packIdentity] of the copy as it came. [unread]: its tiles that cannot be read. [need]: the bytes to be free.
     */
    data class Archive(
        val layer: BlockLayer, val copy: String, val display: String, val dataset: String, val bytes: Long, val modified: Long, val identity: String,
        val maxZoom: Int, val header: String, val attribution: String = "", val first: Account? = null, val second: Account? = null,
        val gone: Boolean = false, val stays: Stays? = null, val unread: Long = 0, val need: Long = 0, val tries: Int = 0,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "layer" to layer.route, "copy" to copy, "display" to display, "dataset" to dataset, "bytes" to bytes, "modified" to modified, "identity" to identity,
            "maxZoom" to maxZoom, "header" to header, "attribution" to attribution, "first" to first?.json(), "second" to second?.json(), "gone" to gone,
            "stays" to stays?.key, "unread" to unread, "need" to need, "tries" to tries,
        )
    }

    /** [updating]: the area that takes this one's place ("Update from ..."). [removed]: it leaves the phone, and a start that finds it goes on with that. */
    data class Area(
        val id: String, val name: String, val mount: String, val createdAt: Long, val box: PackBounds, val minZoom: Int, val maxZoom: Int, val demMaxZoom: Int?,
        val archives: List<Archive>, val dataMs: Long? = null, val updating: String? = null, val removed: Boolean = false,
    ) {
        val bytes: Long get() = archives.sumOf { it.bytes }
        fun archive(l: BlockLayer) = archives.firstOrNull { it.layer == l }

        /** When its map was made, where the file says it; else the date of its files. */
        val dateMs: Long get() = dataMs ?: archives.maxOf { it.modified }
        fun json(): Map<String, Any?> = linkedMapOf(
            "version" to VERSION, "id" to id, "name" to name, "mount" to mount, "createdAt" to createdAt, "box" to box.toList(), "minZoom" to minZoom, "maxZoom" to maxZoom,
            "demMaxZoom" to demMaxZoom, "dataMs" to dataMs, "updating" to updating, "removed" to removed, "archives" to archives.map { it.json() },
        )
    }

    /** One file to add, copied to [part] already and checked. [dateMs]: the original's, where it is known. */
    class Incoming(val part: File, val layer: BlockLayer, val display: String, val fileName: String, val box: PackBounds, val minZoom: Int, val maxZoom: Int, val attribution: String, val dateMs: Long?, val dataMs: Long?)

    /** [again]: the same files as those of an area that is here. */
    class Added(val area: Area, val again: Boolean)

    /** The user removes the area while it is worked on. */
    private class Gone : IOException("removed")

    private val unpacker = Unpacker(store, free)
    private val working = Any()
    private val areas = LinkedHashMap<String, Area>() // guarded by itself

    /** Those that [remove] waits to take: the work on them ends. */
    private val leaving: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Folders whose note could not be read: neither used nor deleted. */
    @Volatile var unreadable: List<String> = emptyList()
        private set

    /** The area worked on, with its percent. */
    @Volatile var progress: Pair<String, Int>? = null
        private set

    init {
        val bad = ArrayList<String>()
        for (f in dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(NEW) }.sortedBy { it.name }) {
            val a = try { parse(File(f, NOTE).readText()).takeIf { it.id == f.name } } catch (e: IOException) { null } catch (e: RuntimeException) { null }
            if (a == null) bad += f.name else areas[a.id] = a
        }
        unreadable = bad
    }

    /** Those on the phone, the oldest first. */
    fun all(): List<Area> = synchronized(areas) { areas.values.filter { !it.removed } }.sortedBy { it.createdAt }
    fun get(id: String): Area? = synchronized(areas) { areas[id] }
    private fun known(): List<Area> = synchronized(areas) { areas.values.toList() }
    fun folder(id: String) = File(dir, id)
    fun copyOf(a: Area, x: Archive): File = File(x.copy).let { if (it.isAbsolute) it else File(folder(a.id), x.copy) }

    /** What the maps are opened from ([PackSet.open]): the copy until its first account is complete, then the store. Reads the notes alone. */
    fun mounts(): List<PackSet.Mount> = all().map { a -> PackSet.Mount(a.mount, a.archive(BlockLayer.ELEVATION)?.let { mount(a, it) }, a.archive(BlockLayer.MAP)?.let { mount(a, it) }) }

    private fun mount(a: Area, x: Archive): PackSet.Mount.Archive {
        val file = copyOf(a, x)
        return PackSet.Mount.Archive(file) { label ->
            if (x.first == null) Pack(label, file, x.identity.takeIf { file.length() == x.bytes })
            else Pack(label, file, StoredArchive(store, x.layer, x.dataset, a.id, PmtilesHeader.decode(unhex(x.header))), x.bytes, x.modified, x.identity)
        }
    }

    /** The [packIdentity] of every archive here, whose contour tiles are kept. */
    fun identities(): List<String> = all().flatMap { a -> a.archives.map { it.identity } }

    /** Of the areas that another takes the place of: the datasets that the user gave up, and the maps' names as datasets. */
    fun givenUp(): Set<String> = all().filter { it.updating != null }.flatMapTo(HashSet()) { a -> a.archives.map { it.dataset } + "map:${a.mount}" }

    // ---- Adding ----

    /**
     * Makes an area of [files], whose parts move into its folder, and puts it on the list. The same files again give the area that is here: a copy it no
     * longer needs is dropped, one that it lacks or whose tiles are not all in the store is taken. [taken]: the names of the maps that are here.
     */
    fun add(files: List<Incoming>, name: String, graph: Pair<File, String>? = null, taken: Set<String> = emptySet()): Added = synchronized(working) {
        require(files.isNotEmpty() && files.distinctBy { it.layer }.size == files.size) { "one file of a kind" }
        val hashes = files.map { unpacker.dataset(it.part) }
        val id = idOf(hashes)
        get(id)?.takeIf { it.removed }?.let { check(finishRemoval(it)) { "the area is still being removed" } }
        val old = get(id)
        if (old != null) return Added(again(old, files, hashes), again = true)
        check(!folder(id).exists()) { "this file is on the phone already, and its area cannot be read" }
        val fresh = File(dir, "$NEW$id")
        fresh.deleteRecursively()
        if (!fresh.mkdirs()) throw IOException("the folder for the file could not be made")
        val shown = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { n -> n !in taken && known().none { it.name == n } }
        val mount = generateSequence(1) { it + 1 }.map { if (it == 1) "$name (file)" else "$name (file $it)" }.first { n -> known().none { it.mount == n } }
        val archives = files.zip(hashes) { f, hash ->
            at(Step.MOVE, f.part)
            val copy = File(fresh, f.fileName)
            f.dateMs?.takeIf { it in 1..now() }?.let { f.part.setLastModified(it) }
            ReplaceFile.replace(f.part, copy)
            archiveOf(f, copy, hash)
        }
        graph?.let { (part, to) -> ReplaceFile.replace(part, File(fresh, to)) }
        val dem = files.firstOrNull { it.layer == BlockLayer.ELEVATION }
        val map = files.firstOrNull { it.layer == BlockLayer.MAP }
        val a = Area(
            id, shown, mount, now(), files.map { it.box }.reduce(PackBounds::union), files.minOf { it.minZoom }, (map ?: dem!!).maxZoom, dem?.maxZoom,
            archives, dataMs = files.firstNotNullOfOrNull { it.dataMs },
        )
        at(Step.NOTE, fresh)
        ReplaceFile.write(File(fresh, NOTE), MiniJson.encode(a.json()))
        at(Step.MOVE, fresh)
        ReplaceFile.atomicRename(fresh, folder(id))
        BlockStore.syncFolder(dir)
        synchronized(areas) { areas[id] = a }
        // Without a record nothing is unpacked ([step]); the next start puts it on the list again.
        if (!host.record(a)) host.told("${a.name}: the area list could not be saved")
        host.reopen()
        return Added(a, again = false)
    }

    private fun archiveOf(f: Incoming, copy: File, hash: String) = Archive(
        f.layer, copy.name, f.display, hash, copy.length(), copy.lastModified(), packIdentity(copy), f.maxZoom,
        java.io.DataInputStream(copy.inputStream()).use { s -> ByteArray(PmtilesHeader.SIZE).also { b -> s.readFully(b) } }.let(Sha256::toHex),
        f.attribution,
    )

    private fun again(old: Area, files: List<Incoming>, hashes: List<String>): Area {
        for ((f, hash) in files.zip(hashes)) {
            val x = old.archives.first { it.layer == f.layer && it.dataset == hash }
            val copy = copyOf(old, x)
            val good = if (x.gone) unpacker.account(f.part, old.id, hash).complete else copy.isFile && stamp(copy) == x.bytes to x.modified
            if (good) f.part.delete() else {
                at(Step.MOVE, f.part)
                f.part.setLastModified(x.modified)
                // The note first: whatever a kill leaves of the copy is then hashed and unpacked before anything goes by it.
                set(old.id, x.layer) { it.copy(first = null, second = null, gone = false, stays = null, unread = 0, tries = 0) }
                ReplaceFile.replace(f.part, copy)
                set(old.id, x.layer) { it.copy(modified = copy.lastModified()) }
            }
        }
        val a = get(old.id)!!
        if (host.areas()?.contains(a.id) == false && a.updating == null) host.record(a)
        host.reopen()
        return a
    }

    // ---- The work ----

    /** At the app's start: folders of an import that did not end go, areas the list lost come back, a removal goes on; then [work]. */
    fun begin() {
        synchronized(working) {
            dir.listFiles { f -> f.isDirectory && f.name.startsWith(NEW) }.orEmpty().forEach { it.deleteRecursively() }
            val listed = host.areas()
            for (a in known()) when {
                listed == null -> {}
                a.removed && a.id in listed -> note(a.copy(removed = false)) // the list was not saved without it
                a.removed -> finishRemoval(a)
                a.id !in listed && a.updating == null -> if (host.record(a)) host.told("${a.name}: put on the list again from its files")
            }
        }
        work()
    }

    /** Takes every file as far as it goes now. An area added meanwhile has a call of its own. */
    fun work() {
        for (id in known().map { it.id }) synchronized(working) {
            try {
                val a = get(id)?.takeIf { !it.removed } ?: return@synchronized
                if (a.updating != null && replaced(a)) return@synchronized
                for (x in a.archives) step(id, x.layer)
            } catch (e: Gone) {
                // its removal waits for [working]
            } catch (e: UnpackBusyException) {
                host.told("$id: ${e.message}") // the next call
            } catch (e: IOException) {
                host.told("$id: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                progress = null
            }
        }
    }

    private fun step(id: String, l: BlockLayer) {
        fun x() = get(id)?.takeIf { !it.removed && id !in leaving }?.archive(l) ?: throw Gone()
        val copy = copyOf(get(id) ?: return, x())
        if (x().gone) return
        if (!copy.isFile) {
            // Gone by this class's own delete, or by another hand: only an account says that nothing is lost.
            set(id, l) { if (it.second != null) it.copy(gone = true, stays = null) else it.copy(stays = Stays.MISSING) }
            return
        }
        if (stamp(copy) != x().bytes to x().modified || x().stays == Stays.CHANGED) {
            if (hash(id, copy) != x().dataset) return stay(id, l, Stays.CHANGED)
            set(id, l) { it.copy(modified = copy.lastModified(), stays = null) }
        }
        x().first?.let { first ->
            if (first.start == start || x().second?.start == start) return
            if (second(id, l, copy)) return
        }
        unpack(id, l, copy)
    }

    private fun unpack(id: String, l: BlockLayer, copy: File) {
        val a = get(id) ?: return
        val x = a.archive(l)!!
        if (x.stays == Stays.REFUSED || x.stays == Stays.DAMAGED || x.tries >= MOST_TRIES) return
        // Protected only while its area is on the list: a block nobody owns could be cleared.
        if (host.areas()?.contains(id) != true) return
        at(Step.UNPACK, copy)
        val before = a.archives.takeWhile { it.layer != l }.sumOf { it.bytes }
        val account = try {
            unpacker.unpack(copy, id, rank = x.maxZoom, dataset = x.dataset) { done, of ->
                onStep(id)
                progress = id to ((before + (if (of == 0) 0.0 else x.bytes.toDouble() * done / of)) * 100 / a.bytes).toInt().coerceIn(0, 99)
            }.account
        } catch (e: NotEnoughSpaceException) {
            return set(id, l) { it.copy(stays = Stays.SPACE, need = e.needBytes) }
        } catch (e: UnpackRefusedException) {
            host.told("${a.name}: ${e.message}")
            return stay(id, l, Stays.REFUSED)
        } catch (e: UnpackBusyException) {
            throw e
        } catch (e: Gone) {
            throw e
        } catch (e: IOException) {
            set(id, l) { it.copy(stays = Stays.FAILED, tries = it.tries + 1) }
            throw e
        }
        if (stamp(copy) != x.bytes to x.modified) return // looked at again before anything goes by it
        when {
            account.complete -> set(id, l) { it.copy(first = Account(x.dataset, start, now()), second = null, stays = null, unread = 0, need = 0, tries = 0) }.also { host.reopen() }
            account.worthRetrying -> set(id, l) { it.copy(stays = Stays.FAILED, tries = it.tries + 1) }
            else -> set(id, l) { it.copy(stays = Stays.DAMAGED, unread = unread(account), tries = 0) }
        }
        host.told("${a.name}, ${l.route}: ${account.stored} of ${account.addressed} tiles, ${account.missing}")
    }

    private fun unread(a: UnpackAccount) = a.missing.values.sum()

    /**
     * The account of a later start, and then the delete: the one place where a copy goes. False: the store does not have it all any more, so the first
     * account is taken back and the copy is read again.
     */
    private fun second(id: String, l: BlockLayer, copy: File): Boolean {
        val x = get(id)?.archive(l) ?: return true
        fun listed() = host.areas()?.contains(id) == true
        if (!listed()) return true
        val was = stamp(copy)
        at(Step.SECOND, copy)
        // The bytes themselves, whatever the date says: this is the file about to be deleted.
        if (hash(id, copy) != x.dataset) { stay(id, l, Stays.CHANGED); return true }
        val account = unpacker.account(copy, id, x.dataset) { _, _ -> onStep(id) }
        if (!account.complete) {
            set(id, l) { it.copy(first = null, second = null) }
            host.told("$id, ${l.route}: the second account is not complete: ${account.missing}")
            host.reopen()
            return false
        }
        set(id, l) { it.copy(second = Account(x.dataset, start, now()), stays = null) }
        if (stamp(copy) != was || !listed() || id in leaving) return true
        at(Step.DELETE, copy)
        if (!copy.delete()) { host.told("$id: ${copy.name} could not be deleted"); return true }
        set(id, l) { it.copy(gone = true) }
        host.told("$id, ${l.route}: its copy went, ${account.stored} tiles are in the store")
        return true
    }

    private fun onStep(id: String) {
        if (id in leaving) throw Gone()
        pace()
    }

    private fun hash(id: String, f: File) = unpacker.dataset(f) { _, _ -> onStep(id) }
    private fun stamp(f: File) = f.length() to f.lastModified()
    private fun stay(id: String, l: BlockLayer, why: Stays) = set(id, l) { it.copy(stays = why) }

    // ---- Leaving ----

    /** The bytes of area [id]'s folder. */
    fun copiesBytes(id: String): Long = folder(id).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** What the store has of area [id]: the blocks its files made. */
    fun blocksOf(id: String): BlockSet = get(id)?.archives.orEmpty().fold(BlockSet.EMPTY) { all, x -> all.plus(unpacker.wanted(x.layer, x.dataset, id)) }

    /**
     * [id] is about to leave the list: its work ends, and it is written down that it goes. [act] takes it off the list with the blocks it is given and
     * says whether they are let go; false (the list could not be read whole): its note stays, and a later start lets them go. Thrown out of [act]:
     * nothing changed.
     */
    fun <T> remove(id: String, act: (BlockSet) -> Pair<T, Boolean>): T {
        leaving += id
        try {
            return synchronized(working) {
                val was = get(id)
                val (out, released) = try {
                    was?.let { note(it.copy(removed = true)) }
                    act(blocksOf(id))
                } catch (t: Throwable) {
                    was?.let { a -> runCatching { note(a) }.onFailure(t::addSuppressed) }
                    throw t
                }
                if (was != null) {
                    host.reopen()
                    if (released) drop(id)
                }
                out
            }
        } finally {
            leaving -= id
        }
    }

    /** The blocks of [a], which the list has no more, let go, then its folder; false: not yet. */
    private fun finishRemoval(a: Area): Boolean {
        if (host.areas()?.contains(a.id) != false) return false
        if (!host.release(a.id, blocksOf(a.id))) return false
        drop(a.id)
        return true
    }

    private fun drop(id: String) {
        folder(id).deleteRecursively()
        if (!folder(id).exists()) synchronized(areas) { areas.remove(id) }
    }

    /**
     * "Update from ...": the area [by] of the source takes the place of [id]. [act] changes the list. Until [by] is whole everything of the file stays but
     * the blocks whose new ones came; then the rest goes ([replaced]).
     */
    fun <T> replace(id: String, by: String, act: () -> T): T {
        leaving += id
        try {
            return synchronized(working) {
                val a = get(id)?.takeIf { !it.removed } ?: throw NoSuchElementException("no file's area '$id'")
                note(a.copy(updating = by))
                try { act() } catch (t: Throwable) { runCatching { note(a) }.onFailure(t::addSuppressed); throw t }
            }
        } finally {
            leaving -= id
        }
    }

    /** Whether [a] went, its successor being whole or removed. */
    private fun replaced(a: Area): Boolean {
        val listed = host.areas() ?: return true
        if (a.id in listed) { note(a.copy(updating = null)); return false } // the list was never saved without it
        if (a.updating!! in listed && !host.isWhole(a.updating)) return true
        note(a.copy(removed = true))
        host.reopen()
        finishRemoval(get(a.id)!!)
        return true
    }

    /** The user gave the area another name: what the list lost comes back by it. */
    fun rename(id: String, name: String) { synchronized(working) { get(id)?.let { if (it.name != name) note(it.copy(name = name)) } } }

    // ---- The notes ----

    private fun note(a: Area) {
        val f = File(folder(a.id), NOTE)
        at(Step.NOTE, f)
        ReplaceFile.write(f, MiniJson.encode(a.json()))
        synchronized(areas) { areas[a.id] = a }
    }

    private fun set(id: String, l: BlockLayer, f: (Archive) -> Archive) {
        val a = get(id) ?: return
        val new = a.copy(archives = a.archives.map { if (it.layer == l) f(it) else it })
        if (new != a) note(new)
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "start" to start, "progress" to progress?.let { mapOf("id" to it.first, "percent" to it.second) }, "unreadable" to unreadable,
        "areas" to known().map { a -> a.json() + mapOf("copies" to a.archives.count { copyOf(a, it).isFile }) },
    )

    companion object {
        const val DIR = "imports"
        const val NOTE = "area.json"
        const val VERSION = 1

        /** A folder an import has not finished. */
        private const val NEW = "new-"

        /** After so many unpackings that failed though the file is whole, the copy stays for good. */
        const val MOST_TRIES = 5
        private val MOUNT = Regex(".* \\(file( \\d+)?\\)")

        /** Whether [name], a record's `pack` or a map's name, is of a file's area. */
        fun isMount(name: String?): Boolean = name != null && MOUNT.matches(name)

        /** The id of the area made of files with these [datasets]: the same files give the same. */
        fun idOf(datasets: List<String>): String = "a" + Sha256.hex(("file:" + datasets.sorted().joinToString(",")).encodeToByteArray()).take(16)

        private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

        internal fun parse(text: String): Area {
            val m = MiniJson.parseObject(text)
            fun Map<*, *>.long(k: String) = (this[k] as? Number)?.toLong()
            fun Map<*, *>.text(k: String) = this[k] as? String ?: throw IllegalArgumentException("no $k")
            require(m.long("version") == VERSION.toLong()) { "a newer note" }
            fun account(v: Any?) = (v as? Map<*, *>)?.let { Account(it.text("dataset"), it.text("start"), it.long("at") ?: 0L) }
            val box = (m["box"] as List<*>).map { (it as Number).toDouble() }
            return Area(
                m.text("id"), m.text("name"), m.text("mount"), m.long("createdAt") ?: 0L, PackBounds(box[0], box[1], box[2], box[3]),
                m.long("minZoom")!!.toInt(), m.long("maxZoom")!!.toInt(), m.long("demMaxZoom")?.toInt(),
                (m["archives"] as List<*>).map { v ->
                    val x = v as Map<*, *>
                    Archive(
                        BlockLayer.entries.first { it.route == x["layer"] }, x.text("copy"), x.text("display"), x.text("dataset"), x.long("bytes")!!, x.long("modified")!!,
                        x.text("identity"), x.long("maxZoom")!!.toInt(), x.text("header"), x["attribution"] as? String ?: "", account(x["first"]), account(x["second"]),
                        x["gone"] == true, Stays.entries.firstOrNull { it.key == x["stays"] }, x.long("unread") ?: 0L, x.long("need") ?: 0L, x.long("tries")?.toInt() ?: 0,
                    )
                },
                m.long("dataMs"), m["updating"] as? String, m["removed"] == true,
            )
        }
    }
}
