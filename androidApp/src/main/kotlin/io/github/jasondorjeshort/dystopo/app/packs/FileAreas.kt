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
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackRefusedException
import io.github.jasondorjeshort.dystopo.packs.PackArchiveInfo
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackNames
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
 * read, no space, a write that failed, a folder whose names could not be put on the disk ([secured]). [Archive.stays] says why. A kill anywhere leaves a state from which [work] goes on.
 *
 * **The note is there twice** ([NOTE], then [SPARE]): once a copy went, it alone says which blocks are the map. One that cannot be read is taken from the
 * other and written again at [begin]; where neither can be, the area is [unreadable] and its row says so.
 *
 * **"Update from ..."** ([replace]): the file's area leaves the list, and goes only once the area in its place is on the list and whole. Should that one
 * leave the list before, the file's area comes back ([back]), with what is left of it.
 *
 * **A map file of an app before the areas** (a pack, T587) goes the same way from where it lies ([adopt]): nothing is moved or copied, [Archive.copy] is its
 * whole path, and while the note says so it is no pack any more ([claims]). It is the user's only one, so it is held to its size and date before it goes
 * with its area ([deletePack]): another file of that name is none of ours.
 *
 * Everything that changes an area runs under a lock of its own ([locked]), so that a file being read holds up no other area. Not on the UI thread.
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
    enum class Step { MOVE, NOTE, UNPACK, SECOND, DELETE, DROP }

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

        /** T587: false at a start that could not read the area list as it was: no file is unpacked, given another state or deleted then. */
        fun listWhole(): Boolean = true

        /** T587: what was made of the pack's file [copy] and lies beside it (its routing graph, its search index); it goes with the area. */
        fun beside(copy: File): List<File> = emptyList()

        /** T590: whether the packs' files wait with their unpacking, for the room it takes; one that is under way stops at the next tile and [goOn] resumes it. */
        fun isHeld(): Boolean = false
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
     * [metadata]: the archive's own, as text, so that the map is opened without a look into the store; null: too large, or none. [pieces]: how many
     * files the store had of it at the last account; [lost]: how many of them it has no more, the copy being gone too.
     */
    data class Archive(
        val layer: BlockLayer, val copy: String, val display: String, val dataset: String, val bytes: Long, val modified: Long, val identity: String,
        val maxZoom: Int, val header: String, val attribution: String = "", val first: Account? = null, val second: Account? = null,
        val gone: Boolean = false, val stays: Stays? = null, val unread: Long = 0, val need: Long = 0, val tries: Int = 0,
        val metadata: String? = null, val pieces: Long = 0, val lost: Long = 0,
    ) {
        /** T587: a pack's file, where it always was. */
        val isPack: Boolean get() = File(copy).isAbsolute

        /** T587: the file ends before its own header says; it is not drawn ([PackSet.open]). */
        val isShort: Boolean get() = runCatching { PackArchiveInfo.expectedBytes(PmtilesHeader.decode(unhex(header))) > bytes }.getOrDefault(false)
        fun json(): Map<String, Any?> = linkedMapOf(
            "layer" to layer.route, "copy" to copy, "display" to display, "dataset" to dataset, "bytes" to bytes, "modified" to modified, "identity" to identity,
            "maxZoom" to maxZoom, "header" to header, "attribution" to attribution, "first" to first?.json(), "second" to second?.json(), "gone" to gone,
            "stays" to stays?.key, "unread" to unread, "need" to need, "tries" to tries, "pieces" to pieces, "lost" to lost, "metadata" to metadata,
        )
    }

    /** [updating]: the area that takes this one's place ("Update from ..."). [removed]: it leaves the phone, and a start that finds it goes on with that. */
    data class Area(
        val id: String, val name: String, val mount: String, val createdAt: Long, val box: PackBounds, val minZoom: Int, val maxZoom: Int, val demMaxZoom: Int?,
        val archives: List<Archive>, val dataMs: Long? = null, val updating: String? = null, val removed: Boolean = false,
    ) {
        val bytes: Long get() = archives.sumOf { it.bytes }

        /** The share of its block files that it has; one that is drawn from its copy has all of them. */
        val heldShare: Double get() = archives.filter { it.first != null }.let { l -> l.sumOf { it.pieces }.let { if (it == 0L) 1.0 else 1 - l.sumOf { x -> x.lost }.toDouble() / it } }
        fun archive(l: BlockLayer) = archives.firstOrNull { it.layer == l }

        /** T587: the name of the pack that it was made of; null: it was made of opened files. */
        val pack: String? get() = archives.firstOrNull { it.isPack }?.let { PackNames.parse(File(it.copy).name)?.pack }

        /** When its map was made, where the file says it; else the date of its files. */
        val dateMs: Long get() = dataMs ?: archives.maxOf { it.modified }
        fun json(): Map<String, Any?> = linkedMapOf(
            "version" to VERSION, "id" to id, "name" to name, "mount" to mount, "createdAt" to createdAt, "box" to box.toList(), "minZoom" to minZoom, "maxZoom" to maxZoom,
            "demMaxZoom" to demMaxZoom, "dataMs" to dataMs, "updating" to updating, "removed" to removed, "archives" to archives.map { it.json() },
        )
    }

    /** One file to add, copied to [part] already and checked. [dateMs]: the original's, where it is known. */
    class Incoming(val part: File, val layer: BlockLayer, val display: String, val fileName: String, val box: PackBounds, val minZoom: Int, val maxZoom: Int, val attribution: String, val dateMs: Long?, val dataMs: Long?)

    /** T587: a pack as [adopt] takes it: [files] where they lie ([Incoming.part]), with their [hashes]; [shown] and [createdAt] as its row had them. */
    class FromPack(val pack: String, val shown: String, val createdAt: Long, val files: List<Incoming>, val hashes: List<String>)

    /** [again]: the same files as those of an area that is on the list; not where another was taking its place: then it came back. */
    class Added(val area: Area, val again: Boolean)

    /** The user removes the area while it is worked on. */
    private class Gone : IOException("removed")
    private class Held : IOException("waits for a download")

    private val unpacker = Unpacker(store, free)
    private val areas = LinkedHashMap<String, Area>() // guarded by itself

    /** One for each area; [naming] is taken inside it, never around it. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private inline fun <T> locked(id: String, act: () -> T): T = synchronized(locks.getOrPut(id) { Any() }, act)

    /** Held while a new area gets its names and its folder. */
    private val naming = Any()

    /** The owners of the blocks that are given up, and their maps as datasets. */
    @Volatile private var givenUp: Pair<Set<String>, Set<String>> = emptySet<String>() to emptySet()

    /** T587: the packs' files that belong to an area, by path, with the size and date of each. */
    @Volatile private var claimed: Map<String, List<Pair<Long, Long>>> = emptyMap()

    /** Those that [remove] waits to take: the work on them ends. */
    private val leaving: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Folders neither of whose notes could be read: not used, and deleted by the user's Remove alone. */
    @Volatile var unreadable: List<String> = emptyList()
        private set

    /** T587: whether [id] has blocks here, though nobody knows which files they came of: they stay as long as it is not removed. */
    fun isUnread(id: String): Boolean = id in unreadable && id !in leaving

    /** The area worked on, with its percent. */
    @Volatile var progress: Pair<String, Int>? = null
        private set

    /** T587: the areas whose two notes are not the same: written again by [begin], and no copy goes before they are. */
    private val mending: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        fun text(f: File) = try { f.readText() } catch (e: IOException) { null }
        fun read(f: File, text: String?) = try { text?.let(::parse)?.takeIf { it.id == f.name } } catch (e: RuntimeException) { null }
        val bad = ArrayList<String>()
        for (f in dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(NEW) }.sortedBy { it.name }) {
            val (note, spare) = NOTES.map { text(File(f, it)) }
            val a = read(f, note) ?: read(f, spare)
            if (a == null) bad += f.name else areas[a.id] = a
            if (a != null && note != spare) mending += a.id // damaged, or killed between the two
        }
        unreadable = bad
        changed()
    }

    private fun changed() {
        val u = all().filter { it.updating != null }
        givenUp = u.mapTo(HashSet()) { it.id } to u.mapTo(HashSet()) { "map:${it.mount}" }
        claimed = known().flatMap { it.archives }.filter { it.isPack }.groupBy({ it.copy }, { it.bytes to it.modified })
    }

    /** T587: whether [f] is a pack's file that belongs to an area, so no pack any more ([PackSet.catalog]). One of another size or date came since, and is one. */
    fun claims(f: File): Boolean = claimed[f.absolutePath]?.let { stamp(f) in it } == true

    /** Those on the phone, the oldest first. */
    fun all(): List<Area> = synchronized(areas) { areas.values.filter { !it.removed } }.sortedBy { it.createdAt }
    fun get(id: String): Area? = synchronized(areas) { areas[id] }
    private fun known(): List<Area> = synchronized(areas) { areas.values.toList() }
    fun folder(id: String) = File(dir, id)
    fun copyOf(a: Area, x: Archive): File = File(x.copy).let { if (it.isAbsolute) it else File(folder(a.id), x.copy) }

    /** What the maps are opened from ([PackSet.open]): the copy until its first account is complete, then the store. Reads the notes alone. */
    fun mounts(): List<PackSet.Mount> = all().map { a -> PackSet.Mount(a.mount, a.archive(BlockLayer.ELEVATION)?.let { mount(a, it) }, a.archive(BlockLayer.MAP)?.let { mount(a, it) }, a.pack) }

    private fun mount(a: Area, x: Archive): PackSet.Mount.Archive {
        val file = copyOf(a, x)
        return PackSet.Mount.Archive(file) { label ->
            if (x.first == null && file.isFile) Pack(label, file, x.identity.takeIf { file.length() == x.bytes })
            else Pack(label, file, StoredArchive(store, x.layer, x.dataset, a.id, PmtilesHeader.decode(unhex(x.header)), x.metadata?.let { m -> { MiniJson.parseObject(m) } }), x.bytes, x.modified, x.identity)
        }
    }

    /** The [packIdentity] of every archive here, whose contour tiles are kept. */
    fun identities(): List<String> = all().flatMap { a -> a.archives.map { it.identity } }

    /** Whether the user gave [copy] up: a block of an area that another takes the place of, or its map. By the owner, for another area may have the same file. */
    fun isGivenUp(copy: BlockCopy): Boolean = givenUp.let { (owners, maps) -> copy.owner in owners || copy.dataset in maps }

    // ---- Adding ----

    /**
     * Makes an area of [files], whose parts move into its folder, and puts it on the list. The same files again give the area that is here: a copy it no
     * longer needs is dropped, one that it lacks or whose tiles are not all in the store is taken. Where another was taking its place, it comes back
     * beside that one. [taken]: the names of the maps that are here.
     */
    fun add(files: List<Incoming>, name: String, graph: Pair<File, String>? = null, taken: Set<String> = emptySet()): Added {
        require(files.isNotEmpty() && files.distinctBy { it.layer }.size == files.size) { "one file of a kind" }
        val hashes = files.map { unpacker.dataset(it.part) }
        val id = idOf(hashes)
        return leaving(id) { locked(id) { addLocked(id, files, hashes, name, graph, taken) } }
    }

    private fun addLocked(id: String, files: List<Incoming>, hashes: List<String>, name: String, graph: Pair<File, String>?, taken: Set<String>): Added {
        get(id)?.takeIf { it.removed }?.let { check(finishRemoval(it)) { "the area is still being removed" } }
        val old = get(id)
        if (old != null) {
            if (old.updating != null) synchronized(naming) { back(old, nameOf(old.name, taken, but = id)) }
            return Added(again(get(id)!!, files, hashes), again = old.updating == null)
        }
        val a = synchronized(naming) { made(id, files, hashes, name, graph, taken) }
        // Without a record nothing is unpacked ([step]); the next start puts it on the list again.
        if (!host.record(a)) host.told("${a.name}: the area list could not be saved")
        host.reopen()
        return Added(a, again = false)
    }

    /** T587: whether files of the pack [name] still lie where a pack of that name would be put. */
    fun holdsPack(name: String): Boolean = known().any { a -> a.pack == name && a.archives.any { it.isPack && claims(File(it.copy)) } }

    /** T587: whether there is something to do for a file of this size or more at this start; the notification is not for less. */
    fun hasWork(bytes: Long): Boolean = all().flatMap { it.archives }.filter { !it.gone && it.stays != Stays.DAMAGED && it.stays != Stays.REFUSED && it.tries < MOST_TRIES }.sumOf { it.bytes } >= bytes

    /** T587: whether a pack may become an area now: the list was read whole. */
    fun mayAdopt(): Boolean = host.listWhole() && host.areas() != null

    /** T587: whether the list has area [id] as it was last saved. */
    fun isListed(id: String): Boolean = host.areas()?.contains(id) == true

    /** T587: the key of [f]'s bytes, at the pace of the work. */
    fun hashOf(f: File): String = unpacker.dataset(f) { _, _ -> pace() }

    /**
     * T587: the pack [p] is an area from here on, its files where they are. The note first (now it is a pack no more), then the list, on which the area takes
     * the place of the pack's own ([Host.record]); nothing is unpacked before the disk has that. The same files as those of another area: one beside it.
     */
    fun adopt(p: FromPack): Area {
        require(p.files.isNotEmpty() && p.files.distinctBy { it.layer }.size == p.files.size && p.files.all { it.part.isAbsolute }) { "one file of a kind" }
        val id = idOf(p.hashes).let { if (get(it) == null && !folder(it).exists()) it else idOf(p.hashes + "pack:${p.pack}") }
        return locked(id) {
            val a = synchronized(naming) { made(id, p.files, p.hashes, p.pack, null, emptySet(), p) }
            if (!host.record(a)) host.told("${a.name}: the area list could not be saved")
            host.reopen()
            a
        }
    }

    private fun nameOf(name: String, taken: Set<String>, but: String? = null) =
        generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { n -> n !in taken && known().none { it.id != but && it.name == n } }

    private fun made(id: String, files: List<Incoming>, hashes: List<String>, name: String, graph: Pair<File, String>?, taken: Set<String>, pack: FromPack? = null): Area {
        check(!folder(id).exists()) { "this file is on the phone already, and its area cannot be read" }
        val fresh = File(dir, "$NEW$id")
        fresh.deleteRecursively()
        if (!fresh.mkdirs()) throw IOException("the folder for the file could not be made")
        val shown = pack?.shown ?: nameOf(name, taken)
        // T587: the names of the maps whose notes cannot be read are on the list alone: the new one passes them by.
        val mount = generateSequence(1 + unreadable.size) { it + 1 }.map { if (it == 1) "$name (file)" else "$name (file $it)" }.first { n -> known().none { it.mount == n } }
        val archives = files.zip(hashes) { f, hash ->
            if (pack != null) return@zip archiveOf(f, f.part, hash).copy(copy = f.part.path)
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
            id, shown, mount, pack?.createdAt ?: now(), files.map { it.box }.reduce(PackBounds::union), files.minOf { it.minZoom }, (map ?: dem!!).maxZoom, dem?.maxZoom,
            archives, dataMs = files.firstNotNullOfOrNull { it.dataMs },
        )
        at(Step.NOTE, fresh)
        for (n in NOTES) ReplaceFile.write(File(fresh, n), MiniJson.encode(a.json()))
        at(Step.MOVE, fresh)
        ReplaceFile.atomicRename(fresh, folder(id))
        synchronized(areas) { areas[id] = a; changed() } // before the sync: the folder is there, whatever that says
        store.securedNames(dir) // asked again before a copy goes ([secured])
        return a
    }

    private fun archiveOf(f: Incoming, copy: File, hash: String) = Archive(
        f.layer, copy.name, f.display, hash, copy.length(), copy.lastModified(), packIdentity(copy), f.maxZoom,
        java.io.DataInputStream(copy.inputStream()).use { s -> ByteArray(PmtilesHeader.SIZE).also { b -> s.readFully(b) } }.let(Sha256::toHex),
        f.attribution, metadata = metadataOf(copy),
    )

    private fun metadataOf(copy: File): String? = try {
        Pack("", copy).use { MiniJson.encode(it.metadata) }.takeIf { it.length <= MOST_METADATA }
    } catch (e: IOException) { null } catch (e: RuntimeException) { null }

    private fun again(old: Area, files: List<Incoming>, hashes: List<String>): Area {
        for ((f, hash) in files.zip(hashes)) {
            val x = old.archives.first { it.layer == f.layer && it.dataset == hash }
            val copy = copyOf(old, x).let { if (x.isPack && !(it.isFile && stamp(it) == x.bytes to x.modified)) File(folder(old.id), f.fileName) else it } // T587: never over what lies in a pack's place
            val good = if (x.gone) unpacker.account(f.part, old.id, hash).complete else copy.isFile && stamp(copy) == x.bytes to x.modified
            if (good) { f.part.delete(); set(old.id, x.layer) { it.copy(lost = 0) } } else {
                at(Step.MOVE, f.part)
                f.part.setLastModified(x.modified)
                // The file first: a kill before the note leaves the map drawn as it was, from the store, and [step] finds the copy.
                ReplaceFile.replace(f.part, copy)
                set(old.id, x.layer) { it.copy(first = null, second = null, gone = false, stays = null, unread = 0, tries = 0, lost = 0, modified = copy.lastModified(), copy = if (copy == File(x.copy)) x.copy else copy.name) }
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
        synchronized(naming) { dir.listFiles { f -> f.isDirectory && f.name.startsWith(NEW) }.orEmpty().forEach { it.deleteRecursively() } }
        for (id in known().map { it.id }) locked(id) {
            val a = get(id)
            val listed = host.areas()
            if (a != null && id in mending) try {
                host.told("${a.name}: its two notes are not the same and are written again")
                note(a)
            } catch (e: IOException) { host.told("$id: ${e.message}") } // the next start
            when {
                a == null || listed == null || a.removed && !host.listWhole() -> {} // T587: a list made again does not say whether it was saved without [a]
                a.removed && a.id in listed -> { note(a.copy(removed = false)); host.reopen() } // the list was not saved without it
                a.removed -> finishRemoval(a)
                a.id !in listed && a.updating == null -> if (host.record(a)) host.told("${a.name}: put on the list again from its files")
            }
        }
        work()
    }

    /** Takes every file, or those of the area [only], as far as it goes now. An area added meanwhile has a call of its own. Copies that may go are first: they make room. */
    fun work(only: String? = null) {
        if (!host.listWhole()) return
        for (id in known().sortedBy { a -> a.archives.any { it.first == null } }.map { it.id }.filter { only == null || it == only }) locked(id) {
            try {
                val a = get(id)?.takeIf { !it.removed } ?: return@locked
                if (a.updating != null && replaced(a)) return@locked
                for (x in a.archives) step(id, x.layer)
            } catch (e: Gone) {
                // who takes it waits for its lock
            } catch (e: Held) {
                // [goOn]
            } catch (e: UnpackBusyException) {
                host.told("$id: ${e.message}") // the next call
            } catch (e: IOException) {
                host.told("$id: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                progress = null
            }
        }
    }

    /**
     * T590: the user removed area [by] in this process: the file's map whose place it had is back at once, also at a start that lost the area list ([Host.listWhole]).
     * [work] does nothing then, and the map was on no list until the next start. Deletes nothing.
     */
    fun giveBack(by: String) {
        for (id in all().filter { it.updating == by }.map { it.id }) locked(id) {
            val a = get(id)?.takeIf { !it.removed && it.updating == by } ?: return@locked
            if (host.areas()?.contains(by) == false) replaced(a)
        }
    }

    /** T590: the packs' files whose unpacking waited ([Host.isHeld]), and those that lacked the room. */
    fun goOn() {
        for (a in all()) if (a.pack != null && a.archives.any { it.first == null && !it.gone && (it.stays == null || it.stays == Stays.SPACE) }) work(a.id)
    }

    private fun step(id: String, l: BlockLayer) {
        fun x() = get(id)?.takeIf { !it.removed && id !in leaving }?.archive(l) ?: throw Gone()
        val copy = copyOf(get(id) ?: return, x())
        if (x().gone) {
            // A copy that came again just before a kill: read as a new one.
            if (copy.isFile && hash(id, copy) == x().dataset) set(id, l) { it.copy(first = null, second = null, gone = false, stays = null, lost = 0, modified = copy.lastModified()) }
            else return set(id, l) { it.copy(lost = missing(id, it)) }
        }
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
        if (x.isShort) return stay(id, l, Stays.DAMAGED) // T587: what is not all there is left as it is
        fun held() = a.pack != null && host.isHeld()
        if (held()) return
        at(Step.UNPACK, copy)
        val before = a.archives.takeWhile { it.layer != l }.sumOf { it.bytes }
        val since = System.nanoTime()
        val account = try {
            unpacker.unpack(copy, id, rank = x.maxZoom, dataset = x.dataset) { done, of ->
                onStep(id)
                if (held()) throw Held()
                progress = id to ((before + (if (of == 0) 0.0 else x.bytes.toDouble() * done / of)) * 100 / a.bytes).toInt().coerceIn(0, 99)
            }.account
        } catch (e: NotEnoughSpaceException) {
            host.told("${a.name}, ${l.route}: no room to unpack it: ${e.message}")
            return set(id, l) { it.copy(stays = Stays.SPACE, need = e.needBytes) }
        } catch (e: UnpackRefusedException) {
            host.told("${a.name}: ${e.message}")
            return stay(id, l, Stays.REFUSED)
        } catch (e: UnpackBusyException) {
            throw e
        } catch (e: Gone) {
            throw e
        } catch (e: Held) {
            throw e
        } catch (e: IOException) {
            set(id, l) { it.copy(stays = Stays.FAILED, tries = it.tries + 1) }
            throw e
        }
        if (stamp(copy) != x.bytes to x.modified) return // looked at again before anything goes by it
        when {
            account.complete -> set(id, l) { it.copy(first = Account(x.dataset, start, now()), second = null, stays = null, unread = 0, need = 0, tries = 0, pieces = pieces(id, it), lost = 0) }.also { host.reopen() }
            account.worthRetrying -> set(id, l) { it.copy(stays = Stays.FAILED, tries = it.tries + 1) }
            else -> set(id, l) { it.copy(stays = Stays.DAMAGED, unread = unread(account), tries = 0) }
        }
        host.told("${a.name}, ${l.route}: ${account.stored} of ${account.addressed} tiles, ${account.missing}, unpacked in ${millis(since)} ms")
    }

    private fun unread(a: UnpackAccount) = a.missing.values.sum()

    /**
     * The account of a later start, and then the delete: the one place where a copy goes, and only once the names of all that takes its place are on
     * the disk ([secured]); until then it stays, and each later start makes the account and asks again. False: the store does not have it all any more, so the first
     * account is taken back and the copy is read again.
     */
    private fun second(id: String, l: BlockLayer, copy: File): Boolean {
        val x = get(id)?.archive(l) ?: return true
        fun listed() = host.areas()?.contains(id) == true
        if (!listed()) return true
        val was = stamp(copy)
        at(Step.SECOND, copy)
        val since = System.nanoTime()
        // The bytes themselves, whatever the date says: this is the file about to be deleted.
        if (hash(id, copy) != x.dataset) { stay(id, l, Stays.CHANGED); return true }
        val account = unpacker.account(copy, id, x.dataset) { _, _ -> onStep(id) }
        if (!account.complete) {
            set(id, l) { it.copy(first = null, second = null) }
            host.told("$id, ${l.route}: the second account is not complete: ${account.missing}")
            host.reopen()
            return false
        }
        set(id, l) { it.copy(second = Account(x.dataset, start, now()), stays = null, pieces = pieces(id, it)) }
        if (!secured(id, x)) { host.told("$id, ${l.route}: a folder could not be synced, or the note not written; its copy stays"); return true }
        host.told("$id, ${l.route}: the second account has ${account.stored} of ${account.addressed} tiles, its folders are synced, ${millis(since)} ms")
        if (stamp(copy) != was || !listed() || id in leaving) return true
        if (sharers(id, x).any { (other, y) -> !y.gone && (y.second?.start != start || !secured(other, y)) }) { host.told("$id, ${l.route}: another area needs the file still"); return true }
        at(Step.DELETE, copy)
        if (!copy.delete()) { host.told("$id: ${copy.name} could not be deleted"); return true }
        set(id, l) { it.copy(gone = true) }
        host.told("$id, ${l.route}: its copy went, ${account.stored} tiles are in the store")
        return true
    }

    /**
     * T587: whether a power cut now would leave the blocks and the trunk file of [x], and the note that says whose they are with its second account.
     * It syncs the folders itself: an account reads what the system knows of them, which may be more than the disk has.
     */
    private fun secured(id: String, x: Archive): Boolean =
        (id !in mending || get(id)?.let(::spare) == true) && unpacker.secured(x.layer, x.dataset, id) && listOfNotNull(folder(id), dir, dir.absoluteFile.parentFile).all(store::securedNames)

    private fun onStep(id: String) {
        if (id in leaving) throw Gone()
        pace()
    }

    private fun hash(id: String, f: File) = unpacker.dataset(f) { _, _ -> onStep(id) }
    private fun stamp(f: File) = f.length() to f.lastModified()
    private fun millis(since: Long) = (System.nanoTime() - since) / 1_000_000
    private fun stay(id: String, l: BlockLayer, why: Stays) = set(id, l) { it.copy(stays = why) }

    private fun pieces(id: String, x: Archive): Long = unpacker.pieces(x.layer, x.dataset, id)
    private fun missing(id: String, x: Archive): Long = (x.pieces - pieces(id, x)).coerceAtLeast(0)

    // ---- Leaving ----

    /** [act] with the work on [id] ended: whoever works on it lets go of its lock at the next tile. */
    private inline fun <T> leaving(id: String, act: () -> T): T {
        leaving += id
        try { return act() } finally { leaving -= id }
    }

    /** The bytes of area [id]'s folder, and of its pack's files. */
    fun copiesBytes(id: String): Long = (folder(id).walkTopDown() + get(id)?.archives.orEmpty().filter { it.isPack }.flatMap { ofPack(id, it) }).filter { it.isFile }.sumOf { it.length() }

    /**
     * T587: the other areas here that are made of the very file of [x], a pack's, which area [id] has. Two are where neither note of the first could be read at
     * one start: the file was a pack again and became an area once more, and then the notes could be read. The file stays until each has all of it
     * ([second]), and Remove of one leaves it to the other ([ofPack]).
     */
    private fun sharers(id: String, x: Archive): List<Pair<String, Archive>> =
        if (!x.isPack) emptyList() else all().filter { it.id != id }.flatMap { a -> a.archives.filter { it.copy == x.copy && it.dataset == x.dataset }.map { a.id to it } }

    /**
     * T587: what area [id] alone has of [x] where the packs lie: the file, where it is still the one it was, and what was made of it; nothing beside another file.
     * T590b: what was made stays too while another area here had its file under that name (a newer map of the same name, whose file is gone as well): it may
     * be that one's, and goes with the last of them.
     */
    private fun ofPack(id: String, x: Archive): List<File> =
        File(x.copy).let { f -> if (f.exists() && stamp(f) != x.bytes to x.modified || sharers(id, x).isNotEmpty()) emptyList() else listOf(f) + if (all().any { a -> a.id != id && a.archives.any { it.copy == x.copy } }) emptyList() else host.beside(f) }

    /** T587: whether the pack's files of [a] are gone, now if not before. */
    private fun deletePack(a: Area): Boolean = a.archives.filter { it.isPack }.all { x ->
        ofPack(a.id, x).filter { it.exists() }.all { f -> at(Step.DROP, f); f.delete() || !f.exists() }
    }

    /** What the store has of area [id]: the blocks its files made. T587: without a note, all that is its own. */
    fun blocksOf(id: String): BlockSet {
        val maps = get(id)?.archives?.map { it.layer to it.dataset }
            ?: if (id in unreadable) store.all().filter { it.meta.owner == id && it.meta.origin == BlockOrigin.FILE }.map { it.layer to it.meta.dataset }.distinct() else emptyList()
        return maps.fold(BlockSet.EMPTY) { all, (l, dataset) -> all.plus(unpacker.wanted(l, dataset, id)) }
    }

    /**
     * [id] is about to leave the list: its work ends, and it is written down that it goes. [act] takes it off the list with the blocks it is given and
     * says whether they are let go; false (the list could not be read whole): its note stays, and a later start lets them go. Thrown out of [act]:
     * nothing changed.
     */
    fun <T> remove(id: String, act: (BlockSet) -> Pair<T, Boolean>): T = leaving(id) {
        locked(id) {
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
            } else if (released && id in unreadable) {
                drop(id) // T587: a pack's file is a pack without it, so it is not touched
                if (!folder(id).exists()) unreadable = unreadable - id
            }
            out
        }
    }

    /** The blocks of [a], which the list has no more, let go, then its folder; false: not yet. */
    private fun finishRemoval(a: Area): Boolean {
        if (host.areas()?.contains(a.id) != false) return false
        if (!host.release(a.id, blocksOf(a.id))) return false
        drop(a.id)
        return true
    }

    /** Under another name first: a kill in the middle of the delete would else leave a folder without a note, which refuses its file for good. */
    private fun drop(id: String) {
        // T587: the note is what says that the files are no pack: it goes after them.
        if (get(id)?.let(::deletePack) == false) return host.told("$id: the files of its map could not go") // the next start
        val going = File(dir, NEW + id)
        going.deleteRecursively()
        at(Step.DROP, folder(id))
        if (folder(id).exists()) try { ReplaceFile.atomicRename(folder(id), going) } catch (e: IOException) { return host.told("$id: its folder could not go: ${e.message}") } // the next start
        synchronized(areas) { areas.remove(id); changed() }
        store.securedNames(dir)
        for (f in going.walkBottomUp()) { at(Step.DROP, f); f.delete() }
    }

    /**
     * "Update from ...": the area [by] of the source takes the place of [id]. [act] changes the list. Until [by] is whole everything of the file stays but
     * the blocks whose new ones came; then the rest goes ([replaced]).
     */
    fun <T> replace(id: String, by: String, act: () -> T): T = leaving(id) {
        locked(id) {
            val a = get(id)?.takeIf { !it.removed } ?: throw NoSuchElementException("no file's area '$id'")
            check(a.updating == null) { "this area is being changed" }
            note(a.copy(updating = by))
            try { act() } catch (t: Throwable) { runCatching { note(a) }.onFailure(t::addSuppressed); throw t }
        }
    }

    /**
     * Whether there is nothing more to do for [a]: it waits for the area in its place, or went, that one being on the list and whole. Only that takes
     * what is left of the file: the user agreed to a new map in its place, and to nothing less. Where the list has no such area (removed, given another
     * shape, or the list lost), [a] is on it again.
     */
    private fun replaced(a: Area): Boolean {
        val listed = host.areas() ?: return true
        if (a.id !in listed && a.updating!! in listed) {
            if (!host.isWhole(a.updating)) return true
            note(a.copy(removed = true))
            host.reopen()
            finishRemoval(get(a.id)!!)
            return true
        }
        // On the list itself: it was never saved without it, but blocks may have been replaced since.
        val b = back(a)
        if (a.id !in listed && !host.record(b)) host.told("${b.name}: the area list could not be saved")
        host.reopen()
        host.told("${b.name}: nothing takes its place any more; it is back, ${b.archives.sumOf { it.lost }} pieces short")
        return false
    }

    /** The app's copy of [x] is there and is the file that was added. */
    private fun isIntact(a: Area, x: Archive): Boolean = copyOf(a, x).isFile && x.stays != Stays.CHANGED

    /**
     * No other takes the place of [a] any more. Whose blocks were replaced meanwhile is drawn from its copy and unpacked again; without a copy it says
     * how much is gone. Written before the list has it: from the list alone nobody could tell that blocks are missing.
     */
    private fun back(a: Area, name: String = a.name): Area {
        val b = a.copy(name = name, updating = null, archives = a.archives.map { x ->
            val lost = if (x.first == null) 0L else missing(a.id, x)
            when {
                lost == 0L -> x
                isIntact(a, x) -> x.copy(first = null, second = null, gone = false, tries = 0)
                else -> x.copy(lost = lost)
            }
        })
        note(b)
        return b
    }

    /**
     * The share of each file of [a] that would be gone for good if it came back now: what was replaced and has no copy any more, or only a changed one
     * ([back]). Lists the store.
     */
    fun lostShare(a: Area): Map<BlockLayer, Double> = a.archives.filter { it.first != null && it.pieces > 0 && !isIntact(a, it) }
        .associate { it.layer to missing(a.id, it).toDouble() / it.pieces }.filterValues { it > 0 }

    /** The user gave the area another name: what the list lost comes back by it. */
    fun rename(id: String, name: String) { locked(id) { get(id)?.let { if (it.name != name) note(it.copy(name = name)) } } }

    // ---- The notes ----

    private fun note(a: Area) {
        val f = File(folder(a.id), NOTE)
        at(Step.NOTE, f)
        ReplaceFile.write(f, MiniJson.encode(a.json()))
        synchronized(areas) { areas[a.id] = a; changed() }
        spare(a)
    }

    /** Writes the note once more; false: it could not be, which is no reason to give up what it says, but one to keep a copy ([secured]). */
    private fun spare(a: Area): Boolean = try {
        val f = File(folder(a.id), SPARE)
        at(Step.NOTE, f)
        ReplaceFile.write(f, MiniJson.encode(a.json()))
        mending -= a.id
        true
    } catch (e: IOException) {
        mending += a.id
        host.told("${a.name}: ${e.message}")
        false
    }

    private fun set(id: String, l: BlockLayer, f: (Archive) -> Archive) {
        val a = get(id) ?: return
        val new = a.copy(archives = a.archives.map { if (it.layer == l) f(it) else it })
        if (new != a) note(new)
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "start" to start, "progress" to progress?.let { mapOf("id" to it.first, "percent" to it.second) }, "unreadable" to unreadable,
        "areas" to known().map { a -> a.json() + mapOf("archives" to a.archives.map { it.json() - "metadata" }, "copies" to a.archives.count { copyOf(a, it).isFile }) },
    )

    companion object {
        const val DIR = "imports"
        const val NOTE = "area.json"

        /** T587: the note once more, written after it. */
        const val SPARE = "area.json.spare"
        private val NOTES = listOf(NOTE, SPARE)
        const val VERSION = 1

        /** A folder an import has not finished. */
        private const val NEW = "new-"

        /** After so many unpackings that failed though the file is whole, the copy stays for good. */
        const val MOST_TRIES = 5

        /** Longer metadata is not kept in the note, which is read at each start. */
        private const val MOST_METADATA = 1 shl 18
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
                        x["metadata"] as? String, x.long("pieces") ?: 0L, x.long("lost") ?: 0L,
                    )
                },
                m.long("dataMs"), m["updating"] as? String, m["removed"] == true,
            )
        }
    }
}
