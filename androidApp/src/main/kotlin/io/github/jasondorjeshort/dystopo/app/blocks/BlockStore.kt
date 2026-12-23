package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockName
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.DamagedBlockException
import io.github.jasondorjeshort.dystopo.areas.NewerBlockException
import io.github.jasondorjeshort.dystopo.areas.OpenBlock
import io.github.jasondorjeshort.dystopo.areas.TrunkFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * T570 (ADR 0089 item 4): the saved maps as files, one a block. The bytes are [BlockFile]'s and [TrunkFile]'s
 * (`docs/reference/block-format.md`); this is where they lie and how they are written, read and set aside.
 *
 * Under [root], which lies in the app's `no_backup/` (never cleared as cache, never copied to another phone):
 * - `osm/<set>/` and `dem/<set>/`: the blocks and trunk tiles of one delivery ([BlockMeta], whose id is the folder's name) and
 *   its trunk file, named by [BlockName];
 * - `staging/osm/<set>/`, `staging/dem/<set>/`: blocks a stopped download did not finish, in the same format. No budget evicts
 *   them; [copies] leaves them out and [staged] gives them;
 * - `aside/`: files whose bytes are not what was written, kept for a look and never read again.
 *
 * **The files are the truth.** What is held is read from the names (one file a folder is opened, for what the folder shares).
 * A write goes to a temporary name, is synced, renamed ([ReplaceFile]) and the folder synced; only then do the files it
 * replaces go. Stopped anywhere, a block is the old file, the new one, or both (the pick takes the newer), each whole.
 *
 * A failed checksum moves the file to `aside/`, so the block is no longer held and is wanted again. A file of a newer format
 * is left where it is and reported. An error of the disk itself is neither: the read answers nothing and the file stays.
 *
 * It decides nothing: what to write and what goes is `BlockPlan`'s, by [BlockCopy.id]. Any thread but the UI's.
 */
class BlockStore(
    val root: File,
    private val maxOpen: Int = MAX_OPEN,
    /** For the tests (`BlockStoreTest`): the rename, and the sync of a folder. */
    private val rename: (File, File) -> Unit = ReplaceFile::atomicRename,
    private val syncFolder: (File) -> Unit = Companion::syncFolder,
) : AutoCloseable {
    /** The files of one [BlockMeta] in one place. */
    internal class Folder(val layer: BlockLayer, val staged: Boolean, val meta: BlockMeta) {
        val path = (if (staged) "$STAGING/" else "") + layer.route + "/" + meta.id
    }

    /**
     * One held block, trunk tile, or trunk file; or one tile of a trunk file ([inTrunkFile]), which is picked like any trunk
     * tile but cannot be deleted alone.
     */
    class Held internal constructor(
        private val folder: Folder, private val name: BlockName, val bytes: Long, private val tile: BlockKey? = null,
        /** The write this is of: a later file under the same name is another. */
        internal val write: Any = Any(),
    ) {
        val layer: BlockLayer get() = folder.layer
        val meta: BlockMeta get() = folder.meta
        val staged: Boolean get() = folder.staged
        val isTrunkFile: Boolean get() = name.trunkFile && tile == null
        val inTrunkFile: Boolean get() = tile != null
        val fetchedAtMs: Long get() = name.fetchedAtMs

        /** What it holds; not of a trunk file, which holds many. */
        val key: BlockKey get() = tile ?: BlockKey(layer, name.z, name.x, name.y).also { check(!name.trunkFile) { "a trunk file has no key" } }

        /** The file, from the store's root. */
        internal val path: String get() = folder.path + "/" + name

        val id: String get() = if (tile == null) path else "$path#${tile.z}/${tile.x}/${tile.y}"

        /** As `BlockPick` and `BlockPlan` see it. */
        val copy: BlockCopy get() = BlockCopy(
            id, meta.dataset, if (tile == null) name.depth else tile.z, name.rank, meta.version, name.fetchedAtMs, meta.origin, meta.owner,
        )

        internal fun inTile(key: BlockKey) = Held(folder, name, 0L, key, write)
        internal fun matches(b: OpenBlock) = b.meta.id == meta.id && b.key == key && b.depth == name.depth && b.rank == name.rank && b.fetchedAtMs == name.fetchedAtMs
        internal fun matches(t: TrunkFile.OpenTrunk) = t.meta.id == meta.id && t.layer == layer && t.rank == name.rank && t.fetchedAtMs == name.fetchedAtMs
    }

    /** An open file; reads and the close take its monitor, so a file is never closed under a read. */
    private class Opened(val source: FileRangeSource, val block: OpenBlock?, val trunk: TrunkFile.OpenTrunk?) {
        var closed = false
    }

    /** What a scan and the reads since found wrong; [newer] files are left alone, [aside] ones are in `aside/`. */
    data class Trouble(val newer: List<String>, val aside: List<String>, val foreign: Int, val readErrors: Int, val folderSyncErrors: Int)

    private val lock = Any()
    private var ready = false
    private val blocks = HashMap<Long, List<Held>>()
    private val staging = HashMap<Long, List<Held>>()
    private val trunks = ArrayList<Held>()
    private val folders = HashMap<String, Folder>()
    private val newer = LinkedHashSet<String>()
    private val aside = ArrayList<String>()
    private var foreign = 0
    private var readErrors = 0
    private var folderSyncErrors = 0
    private var tmp = 0L

    /** How long the listing took, once it has been made. */
    @Volatile var scanMs: Long? = null
        private set

    // ---- What is held ----

    private fun code(k: BlockKey): Long = (k.layer.ordinal.toLong() shl 62) or (k.z.toLong() shl 58) or (k.x.toLong() shl 29) or k.y.toLong()

    /** The copies of [key] that count: files, and the tiles of trunk files. */
    fun copies(key: BlockKey): List<Held> {
        val files: List<Held>
        val inFiles: List<Held>
        synchronized(lock) {
            scan()
            files = blocks[code(key)].orEmpty()
            inFiles = if (key.isTrunk) trunks.filter { it.layer == key.layer } else emptyList()
        }
        return files + inFiles.filter { t -> reading(t) { it.trunk!!.counts(key.z, key.x, key.y) } == true }.map { it.inTile(key) }
    }

    /** What a stopped download left of [key], the last fetched first. */
    fun staged(key: BlockKey): List<Held> = synchronized(lock) { scan(); staging[code(key)].orEmpty() }.sortedByDescending { it.fetchedAtMs }

    /** Every file: blocks, trunk tiles and trunk files, then the staged ones. */
    fun all(): List<Held> = synchronized(lock) { scan(); blocks.values.flatten() + trunks + staging.values.flatten() }

    fun trouble(): Trouble = synchronized(lock) { scan(); Trouble(newer.toList(), aside.toList(), foreign, readErrors, folderSyncErrors) }

    /** The files open now. */
    val openFiles: Int get() = synchronized(open) { open.size }

    // ---- Reading ----

    /** Tile z/x/y of [held]: null when it has none there (or can no longer be read), [BlockTile.bytes] null when the source has none. */
    fun tile(held: Held, z: Int, x: Int, y: Int): BlockTile? = reading(held) { o ->
        o.trunk?.tile(z, x, y) ?: o.block?.let { b -> if (BlockKey.of(b.key.layer, z, x, y) == b.key) b.tile(BlockTiles.index(b.key, z, x, y)) else null }
    }

    /** Everything a block holds, each tile checked; null when a part is damaged. */
    fun content(held: Held): BlockContent? = reading(held) { it.block?.content() }

    /** What the archive behind a trunk file said of itself, and its tiles ([TrunkFile.OpenTrunk]). */
    fun <T : Any> trunkFile(held: Held, read: (TrunkFile.OpenTrunk) -> T?): T? = reading(held) { o -> o.trunk?.let(read) }

    private val open = LinkedHashMap<String, Opened>(16, 0.75f, true)

    private fun <T : Any> reading(held: Held, read: (Opened) -> T?): T? {
        while (true) {
            val o = try {
                opened(held) ?: return null
            } catch (e: DamagedBlockException) {
                setAside(held, e.message ?: "damaged")
                return null
            } catch (e: NewerBlockException) {
                synchronized(lock) { if (forget(held, sameWrite = true)) newer += held.path }
                return null
            } catch (e: IOException) {
                gone(held)
                return null
            }
            synchronized(o) {
                if (o.closed) return@synchronized
                return try {
                    read(o)
                } catch (e: DamagedBlockException) {
                    close(held.path)
                    setAside(held, e.message ?: "damaged")
                    null
                } catch (e: IOException) {
                    // An interrupted thread closes the channel under it: the next read opens the file again.
                    close(held.path)
                    gone(held)
                    null
                }
            }
        }
    }

    private fun opened(held: Held): Opened? {
        val path = held.path
        synchronized(open) { open[path] }?.let { return it }
        val fresh = openFile(held)
        val out = ArrayList<Opened>()
        val used = synchronized(open) {
            val other = open[path]
            if (other != null) other.also { out += fresh }
            else {
                open[path] = fresh
                val oldest = open.entries.iterator()
                while (open.size - out.size > maxOpen && oldest.hasNext()) out += oldest.next().value
                open.values.removeAll(out.toSet())
                fresh
            }
        }
        out.forEach { close(it) }
        return used
    }

    private fun openFile(held: Held): Opened {
        val source = FileRangeSource(File(root, held.path))
        try {
            return if (held.isTrunkFile || held.inTrunkFile) {
                val t = TrunkFile.open(source, source.size)
                if (!held.matches(t)) throw DamagedBlockException("not what its name says")
                Opened(source, null, t)
            } else {
                val b = BlockFile.open(source, source.size)
                if (!held.matches(b)) throw DamagedBlockException("not what its name says")
                Opened(source, b, null)
            }
        } catch (e: Throwable) {
            source.close()
            throw e
        }
    }

    private fun close(o: Opened) = synchronized(o) {
        o.closed = true
        runCatching { o.source.close() }
    }

    private fun close(path: String) {
        synchronized(open) { open.remove(path) }?.let { close(it) }
    }

    /** Closes the open files; the store opens them again as they are read. */
    override fun close() {
        synchronized(open) { open.values.toList().also { open.clear() } }.forEach { close(it) }
    }

    /** After an error of the disk: a file that is no longer there is not held; one that is stays. */
    private fun gone(held: Held) = synchronized(lock) {
        if (File(root, held.path).exists()) readErrors++ else forget(held)
    }

    private fun setAside(held: Held, why: String) = synchronized(lock) {
        // Only what is still held: a newer write under this name is not the file that was read.
        if (forget(held, sameWrite = true)) moveAside(File(root, held.path), "${held.path}: $why")
    }

    private fun moveAside(file: File, what: String) {
        aside += what
        val dir = File(root, ASIDE).apply { mkdirs() }
        val base = file.relativeTo(root).invariantSeparatorsPath.replace('/', '_')
        val to = generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) base else "$base.$it") }.first { !it.exists() }
        // One that cannot be moved is not held either; the next start finds it again, and it fails again.
        runCatching { ReplaceFile.atomicRename(file, to) }
    }

    // ---- Writing ----

    /**
     * Writes [block] and only then deletes the copies [frees] names ([BlockCopy.id]: what `CommitAct.Commit` frees, and the
     * staged files the block was completed from). Throws an [IOException] when it cannot be written; nothing is lost then.
     */
    fun commit(block: BlockContent, frees: Collection<String> = emptyList()): Held = write(block, staged = false).also { new ->
        for (id in frees) if (id != new.id) delete(id)
    }

    /**
     * Keeps the tiles of a block a stop left unfinished. What was staged of the same delivery and is not in [block] is carried
     * over into the one file; another version's stays a file of its own.
     */
    fun stage(block: BlockContent): Held {
        val before = staged(block.key).filter { it.meta == block.meta }
        val kept = before.mapNotNull { content(it) }.fold(emptyMap<Int, BlockTile>()) { newest, older -> older.tiles + newest }
        val merged = if (kept.isEmpty()) block else BlockContent(block.key, block.meta, block.fetchedAtMs, kept + block.tiles, block.rank.takeIf { block.key.layer != BlockLayer.MAP })
        return write(merged, staged = true).also { new -> for (b in before) if (b.id != new.id) delete(b.id) }
    }

    /** Rewrites [held] without its levels under [depth] (`ReleaseAct.Cut`); null when it cannot be read. */
    fun cut(held: Held, depth: Int): Held? = content(held)?.let { c ->
        write(c.cut(depth), held.staged).also { new -> if (new.id != held.id) delete(held.id) }
    }

    /**
     * Writes the trunk file of [meta]: [fill] adds the tiles in the order of their ids ([TrunkFile.Writer]). Streamed; an
     * exception out of [fill] leaves nothing.
     */
    fun writeTrunk(
        layer: BlockLayer, meta: BlockMeta, fetchedAtMs: Long, rank: Int = 0, archiveHeader: ByteArray? = null, archiveMetadata: ByteArray? = null,
        fill: (TrunkFile.Writer) -> Unit,
    ): Held = place(Folder(layer, false, meta), BlockName.trunk(rank, fetchedAtMs)) { tmp ->
        RandomAccessFile(tmp, "rw").use { f ->
            f.setLength(0)
            val out = java.io.BufferedOutputStream(FileOutputStream(f.fd), 1 shl 16)
            val w = TrunkFile.Writer({ b, at, n -> out.write(b, at, n) }, layer, meta, fetchedAtMs, rank)
            fill(w)
            val header = w.finish(archiveHeader, archiveMetadata)
            out.flush()
            f.seek(0)
            f.write(header)
        }
    }

    private fun write(b: BlockContent, staged: Boolean): Held {
        val bytes = BlockFile.encode(b)
        return place(Folder(b.key.layer, staged, b.meta), BlockName(b.key.z, b.key.x, b.key.y, b.depth, b.rank, b.fetchedAtMs)) { tmp ->
            FileOutputStream(tmp).use { it.write(bytes) }
        }
    }

    /** Temporary name, sync, rename, the folder's sync; the new file is held from the rename on. */
    private fun place(f: Folder, name: BlockName, write: (File) -> Unit): Held {
        val folder = synchronized(lock) { scan(); folders.getOrPut(f.path) { f } }
        val dir = File(root, folder.path)
        val fresh = !dir.isDirectory
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("${folder.path} could not be made")
        val part = File(dir, "$name.${synchronized(lock) { tmp++ }}${ReplaceFile.TMP_SUFFIX}")
        val target = File(dir, name.toString())
        val held: Held
        try {
            write(part)
            held = Held(folder, name, part.length())
            ReplaceFile.replace(part, target) { from, to ->
                synchronized(lock) {
                    rename(from, to)
                    forget(held)
                    remember(held)
                }
                close(held.path) // the file it replaced, if it was open
            }
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        // The rename stands whatever the folder's sync says: a power cut may undo it, never tear it.
        try {
            syncFolder(dir)
            var up = dir
            while (fresh && up != root.parentFile) {
                up = up.parentFile ?: break
                syncFolder(up)
            }
        } catch (e: IOException) {
            synchronized(lock) { folderSyncErrors++ }
        }
        return held
    }

    /**
     * Deletes the file [id] names; false when it is not held, cannot be deleted, or is one tile of a trunk file, which goes
     * only as a whole (the id of the file itself, from [all]).
     */
    fun delete(id: String): Boolean {
        val held = synchronized(lock) {
            scan()
            val name = BlockName.parse(id.substringAfterLast('/')) ?: return false
            val folder = folders[id.substringBeforeLast('/')] ?: return false
            val among = if (name.trunkFile) trunks else (if (folder.staged) staging else blocks)[code(BlockKey(folder.layer, name.z, name.x, name.y))].orEmpty()
            among.firstOrNull { it.id == id } ?: return false
        }
        close(held.path)
        synchronized(lock) {
            val file = File(root, held.path)
            if (!file.delete() && file.exists()) return false
            forget(held)
        }
        return true
    }

    // ---- The index of what is held: under [lock] ----

    private fun placeOf(held: Held) = if (held.staged) staging else blocks

    private fun remember(held: Held) {
        if (held.isTrunkFile) trunks += held else placeOf(held).let { m -> code(held.key).let { m[it] = m[it].orEmpty() + held } }
    }

    /** Whether a file of [held]'s name was held ([sameWrite]: that very file, not one written over it); it is not after. */
    private fun forget(held: Held, sameWrite: Boolean = false): Boolean {
        fun same(o: Held) = if (sameWrite) o.write === held.write else o.path == held.path
        if (held.isTrunkFile || held.inTrunkFile) return trunks.removeAll { same(it) }
        val m = placeOf(held)
        val k = code(held.key)
        val rest = m[k].orEmpty().filterNot { same(it) }
        val was = rest.size < m[k].orEmpty().size
        if (rest.isEmpty()) m.remove(k) else m[k] = rest
        return was
    }

    private fun scan() {
        if (ready) return
        val t0 = System.nanoTime()
        ready = true
        File(root, ASIDE).listFiles().orEmpty().sorted().forEach { aside += "$ASIDE/${it.name}" }
        for (staged in listOf(false, true)) for (layer in BlockLayer.entries) {
            val base = File(if (staged) File(root, STAGING) else root, layer.route)
            for (dir in base.listFiles { f -> f.isDirectory }.orEmpty().sorted()) scan(dir, layer, staged)
        }
        scanMs = (System.nanoTime() - t0) / 1_000_000
    }

    private fun scan(dir: File, layer: BlockLayer, staged: Boolean) {
        val names = ArrayList<Pair<File, BlockName>>()
        for (f in dir.listFiles().orEmpty()) {
            val version = BlockName.version(f.name)
            val name = BlockName.parse(f.name)
            when {
                f.name.endsWith(ReplaceFile.TMP_SUFFIX) -> f.delete() // a write that was stopped
                name != null && (name.trunkFile || valid(layer, name)) -> names += f to name
                version != null && version > BlockFile.VERSION -> newer += f.relativeTo(root).invariantSeparatorsPath
                else -> foreign++
            }
        }
        // What the folder shares, from the first file that can be read; the ones before it are damaged or newer.
        var folder: Folder? = null
        for ((f, name) in names) {
            if (folder == null) {
                val meta = metaOf(f, name, dir) ?: continue
                folder = Folder(layer, staged, meta).also { folders[it.path] = it }
            }
            remember(Held(folder, name, f.length()))
        }
    }

    private fun valid(layer: BlockLayer, n: BlockName) = runCatching { BlockKey(layer, n.z, n.x, n.y) }.isSuccess

    private fun metaOf(f: File, name: BlockName, dir: File): BlockMeta? = try {
        FileRangeSource(f).use { s ->
            val meta = if (name.trunkFile) TrunkFile.open(s, s.size).meta else BlockFile.open(s, s.size).meta
            if (meta.id != dir.name) throw DamagedBlockException("not this folder's")
            meta
        }
    } catch (e: DamagedBlockException) {
        moveAside(f, "${f.relativeTo(root).invariantSeparatorsPath}: ${e.message}")
        null
    } catch (e: NewerBlockException) {
        newer += f.relativeTo(root).invariantSeparatorsPath
        null
    } catch (e: IOException) {
        readErrors++
        null
    }

    companion object {
        /** Files held open at once: a screen of tiles lies in a handful of blocks; the process has about 1,000 descriptors. */
        const val MAX_OPEN = 32
        const val STAGING = "staging"
        const val ASIDE = "aside"

        /** The store's folder in the app's `no_backup/`. */
        const val DIR = "blocks"

        /** A folder's entries on the disk. Windows, where the unit tests run, has no such call. */
        fun syncFolder(dir: File) {
            if (File.separatorChar == '\\') return
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
