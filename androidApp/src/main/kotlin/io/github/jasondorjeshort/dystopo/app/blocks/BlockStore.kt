package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockName
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTileInfo
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.DamagedBlockException
import io.github.jasondorjeshort.dystopo.areas.DamagedTileException
import io.github.jasondorjeshort.dystopo.areas.NewerBlockException
import io.github.jasondorjeshort.dystopo.areas.NotRewritableException
import io.github.jasondorjeshort.dystopo.areas.OpenBlock
import io.github.jasondorjeshort.dystopo.areas.TrunkFile
import io.github.jasondorjeshort.dystopo.geo.TileId
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** T570: what [BlockStore.tile] answers. */
sealed interface TileAnswer {
    /** The tile, or that the source has none there ([BlockTile.bytes] null). */
    class Here(val tile: BlockTile) : TileAnswer

    /** The copy has nothing there: ask another. */
    data object NotHere : TileAnswer

    /** The copy should have it, and it cannot be read: its bytes are damaged, or the disk failed. Ask another. */
    data object Unreadable : TileAnswer
}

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
 * replaces go, and not at all when the folder could not be synced. No file is ever written over. Stopped anywhere, a block is
 * the old file, the new one, or both (the pick takes the newer), each whole.
 *
 * **Damage.** A head or a block's index that is not what was written moves the file to `aside/`: the block is no longer held
 * and is wanted again. A damaged tile, or a page of a trunk file's index, costs only itself ([TileAnswer.Unreadable]): the
 * file goes on serving the rest. When the source could give the block again its [Held.copy] is then complete only to above
 * that tile, so `BlockPlan` wants it and the new one frees this; a file's or a peer's stays as it is, and the tile is drawn
 * from another copy. That mark lasts as long as the process: after a restart the next read finds it again. Asking what is held
 * moves nothing: a file found damaged then is not listed, and goes aside at the next read or write.
 *
 * A file of a newer format (its name says so) is left where it is and reported. An error of the disk itself is not damage: the
 * read is unreadable and the file stays.
 *
 * It decides nothing: what to write and what goes is `BlockPlan`'s, by [BlockCopy.id]. Any thread but the UI's. One exception (T573a):
 * two copies of a block of which a kill kept the older from going become one at the next start ([warm]).
 *
 * **Dates.** A file fetched while the phone's clock was far ahead would win every pick and never age: [Held.copy] and the name of a
 * new file take such a date for none ([BlockClock], by [clock]).
 *
 * One a folder in the process: [of]. (The constructor is the tests'; a second store on one folder would not see the first's
 * writes, but never deletes the temporary file of one under way.)
 */
class BlockStore internal constructor(
    val root: File,
    private val maxOpen: Int = MAX_OPEN,
    /** The rename, and the sync of a folder. */
    private val rename: (File, File) -> Unit = ReplaceFile::atomicRename,
    private val syncFolder: (File) -> Unit = Companion::syncFolder,
    /** Called as each step of a write or a delete is about to end, for the tests: an [IOException] out of it is the disk's. */
    private val step: (Step, File) -> Unit = { _, _ -> },
    /** T573a: the phone's clock, as far as it can be trusted. */
    private val clock: () -> BlockClock = { BlockClock(System.currentTimeMillis(), BlockClock.WRITTEN_MS) },
) : AutoCloseable {
    internal enum class Step { WRITE, SYNC, READ_BACK, DELETE }

    /** The files of one [BlockMeta] in one place. */
    internal class Folder(val layer: BlockLayer, val staged: Boolean, val meta: BlockMeta) {
        val path = (if (staged) "$STAGING/" else "") + layer.route + "/" + meta.id
        val copyName = meta.dataset + meta.version.name?.let { "@$it" }.orEmpty()
    }

    /** One file from its writing to its delete: what the listing's entries for it share. */
    internal class Write {
        /** The tiles found damaged. */
        @Volatile var damaged: Set<TileId> = emptySet()

        /** Deleted, or about to be: not opened again. */
        @Volatile var gone = false

        /** T572a: the tiles the file holds, once known, where its name does not say it. */
        @Volatile var holds: BlockTiles? = null
    }

    /**
     * One held block, trunk tile, or trunk file; or one tile of a trunk file ([inTrunkFile]), which is picked like any trunk
     * tile but cannot be deleted alone.
     */
    class Held internal constructor(
        private val folder: Folder, private val name: BlockName, val bytes: Long, private val tile: BlockKey? = null,
        internal val write: Write = Write(),
        /** Of one tile of a trunk file: whether it counts as held (whole, and its index page sound). */
        private val counts: Boolean = true,
        private val clock: () -> BlockClock,
    ) {
        val layer: BlockLayer get() = folder.layer
        val meta: BlockMeta get() = folder.meta
        val staged: Boolean get() = folder.staged
        val isTrunkFile: Boolean get() = name.trunkFile && tile == null
        val inTrunkFile: Boolean get() = tile != null
        val fetchedAtMs: Long get() = name.fetchedAtMs

        /** T572a: the copy its tiles are of, named as the held reader names one: `<source>/<route>[@<version>]`. */
        val copyName: String get() = folder.copyName

        /** What it holds; not of a trunk file, which holds many. */
        val key: BlockKey get() = tile ?: BlockKey(layer, name.z, name.x, name.y).also { check(!name.trunkFile) { "a trunk file has no key" } }

        /** The file, from the store's root. */
        internal val path: String get() = folder.path + "/" + name

        val id: String get() = if (tile == null) path else "$path#${tile.z}/${tile.x}/${tile.y}"

        /** As `BlockPick` and `BlockPlan` see it. */
        val copy: BlockCopy get() = clock().of(BlockCopy(id, meta.dataset, depth, name.rank, meta.version, name.fetchedAtMs, meta.origin, meta.owner))

        private val depth: Int? get() {
            val d = (if (tile == null) name.depth else tile.z.takeIf { counts }) ?: return null
            if (meta.origin != BlockOrigin.SOURCE) return d
            // It can be had again: complete to above its first damaged tile, and so wanted.
            val bad = write.damaged.filter { tile == null || it == TileId(tile.z, tile.x, tile.y) }.minOfOrNull { it.z } ?: return d
            return minOf(d, bad - 1).takeIf { it >= key.z }
        }

        /** T572a: what the name says it holds; null when only the file can tell: of a staged one, or one complete to nothing. */
        internal fun named(): BlockTiles? = if (staged) null else (if (tile == null) name.depth else tile.z.takeIf { counts })?.takeIf { it in key.z..key.holds }?.let { BlockTiles.whole(key, it) }

        internal fun fileName() = name
        internal fun inTile(key: BlockKey, counts: Boolean) = Held(folder, name, 0L, key, write, counts, clock)
        internal fun matches(b: OpenBlock) = b.meta.id == meta.id && b.key == key && b.depth == name.depth && b.rank == name.rank && b.fetchedAtMs == name.fetchedAtMs
        internal fun matches(t: TrunkFile.OpenTrunk) = t.meta.id == meta.id && t.layer == layer && t.rank == name.rank && t.fetchedAtMs == name.fetchedAtMs
    }

    /** An open file; reads and the close take its monitor, so a file is never closed under a read. */
    private class Opened(val source: FileRangeSource, val block: OpenBlock?, val trunk: TrunkFile.OpenTrunk?) {
        var closed = false
    }

    /**
     * What the listing and the reads since found wrong: [newer] files are left alone, [aside] ones are in `aside/`, [suspect]
     * ones are damaged and go there at the next read or write, [damagedTiles] are single tiles of files that stay.
     */
    data class Trouble(
        val newer: List<String>, val aside: List<String>, val suspect: List<String>, val damagedTiles: List<String>,
        val foreign: Int, val readErrors: Int, val folderSyncErrors: Int,
    )

    /** A file found damaged when only asked what is held. */
    private class Suspect(val file: File, val name: BlockName, val layer: BlockLayer, val staged: Boolean, val why: String) {
        /** T573a: looked at again, and the disk would not give it: not once more for every tile, but after [reload] or a start. */
        var tried = false
    }

    /**
     * T572a: what one write or delete did to the tiles of [key] held under the copy [copy] ([Held.copyName]), the staged files with
     * the others: the tiles no file holds any more, those that none held before, and whether one is now other bytes than it was.
     */
    class Change(val copy: String, val key: BlockKey, val gone: BlockTiles, val came: BlockTiles, val rewritten: Boolean)

    /**
     * T572a: told of every change of a block or trunk tile after it is made, once a call, under no lock of the store: all three can
     * be empty, when the same tiles lie in another file now. Not of a trunk file. A file found damaged is told of too.
     */
    @Volatile var onChange: ((Change) -> Unit)? = null

    /**
     * T572a: raised whenever a file is placed or is no longer held, before anything it replaces goes, and when a tile is found damaged: a reader that found a tile in no
     * place, while this moved, looks again ([io.github.jasondorjeshort.dystopo.app.online.settled]).
     */
    @Volatile var changes = 0L
        private set

    /** T572a: told of a block whose new file is placed, before those it replaces go: which copy serves it is asked anew. Under no lock. */
    @Volatile var onPlaced: ((BlockKey) -> Unit)? = null

    /** Called before a tile of a listed file is read, for the tests. */
    @Volatile internal var onRead: ((Held) -> Unit)? = null

    /** Changes not told yet. */
    private val untold = ArrayList<Change>()

    private val lock = Any()
    private var ready = false

    /** The first listing is under way: what it finds is no change. */
    private var scanning = false
    private val blocks = HashMap<Long, List<Held>>()
    private val staging = HashMap<Long, List<Held>>()
    private val trunks = ArrayList<Held>()
    private val folders = HashMap<String, Folder>()
    private val newer = LinkedHashSet<String>()
    private val aside = ArrayList<String>()
    private var foreign = 0
    private var readErrors = 0
    private var folderSyncErrors = 0
    private val suspects = ArrayList<Suspect>()

    /** T573a: the blocks written since the listing: none of [clearDoubles]'s. */
    private val written = HashSet<Long>()
    private val warming = Any()
    @Volatile private var warmed = false

    /** The files are listed and looked into ([warm]): a question of them waits for no disk. */
    val listed: Boolean get() = warmed

    /** The names being written: no two writes take one. */
    private val inFlight = HashSet<String>()

    /** How long the listing took, once it has been made. */
    @Volatile var scanMs: Long? = null
        private set

    /** T612: when the last listing began and ended ([System.nanoTime]); 0: not yet. */
    @Volatile var listingFrom = 0L
        private set
    @Volatile var listingTo = 0L
        private set

    /** T612: a question asked before the first listing was made: by which thread, when, and how long until it had its answer. */
    class Wait(val thread: String, val from: Long, val ns: Long)

    private val waited = ArrayList<Wait>()

    /** T612: the first [WAITS_KEPT] of them, in the order they were answered. */
    val waits: List<Wait> get() = synchronized(waited) { waited.toList() }

    /** [body] under the lock, the files listed; a wait for the first listing is noted. */
    private inline fun <T> whenListed(body: () -> T): T {
        val from = if (listingTo == 0L) System.nanoTime() else 0L
        val answer = synchronized(lock) { scan(); body() }
        if (from != 0L) synchronized(waited) { if (waited.size < WAITS_KEPT) waited += Wait(Thread.currentThread().name, from, System.nanoTime() - from) }
        return answer
    }

    // ---- What is held ----

    private fun code(k: BlockKey): Long = (k.layer.ordinal.toLong() shl 62) or (k.z.toLong() shl 58) or (k.x.toLong() shl 29) or k.y.toLong()

    /**
     * The copies of [key]: files, and the tiles of trunk files. A tile that is clipped, or in a damaged page of a trunk file's
     * index, is a copy complete to nothing, which answers only when nothing better does.
     */
    fun copies(key: BlockKey): List<Held> {
        val files: List<Held>
        val inFiles: List<Held>
        synchronized(lock) {
            scan()
            files = blocks[code(key)].orEmpty()
            inFiles = if (key.isTrunk) trunks.filter { it.layer == key.layer } else emptyList()
        }
        return files + inFiles.mapNotNull { t ->
            when (val got = reading(t, asking = true) { it.trunk!!.counts(key.z, key.x, key.y) }) {
                is Got.Value -> got.value?.let { t.inTile(key, it) }
                Got.Damaged -> t.inTile(key, counts = false)
                Got.Lost -> null
            }
        }
    }

    /** What a stopped download left of [key], the last fetched first. */
    fun staged(key: BlockKey): List<Held> = newestFirst(synchronized(lock) { scan(); staging[code(key)].orEmpty() })

    /** Every file: blocks, trunk tiles and trunk files, then the staged ones. */
    fun all(): List<Held> = synchronized(lock) { scan(); blocks.values.flatten() + trunks + staging.values.flatten() }

    /** T572a: the files of [key], the last fetched first and the staged ones last: [copies] without the trunk files, so nothing is opened. */
    fun files(key: BlockKey): List<Held> = whenListed {
        val c = code(key)
        newestFirst(blocks[c].orEmpty()) + newestFirst(staging[c].orEmpty())
    }

    private fun newestFirst(files: List<Held>) = if (files.size < 2) files else clock().let { c -> files.sortedByDescending { c.date(it.fetchedAtMs) } }

    /** T572a: whether it holds neither a block nor a trunk tile, staged ones included. */
    val isEmpty: Boolean get() = whenListed { blocks.isEmpty() && staging.isEmpty() }

    /**
     * T572a: the tiles [held] holds, those found damaged left out. By its name; a staged file is opened for it once in the process.
     * Nothing when it cannot be read. Not of a trunk file.
     */
    fun tilesOf(held: Held): BlockTiles = (listed(held) ?: BlockTiles()) - damagedTiles(held)

    /** T573a: as [tilesOf], those found damaged too; null when the file cannot be read. */
    fun listed(held: Held): BlockTiles? = known(held) ?: reading(held, asking = true) { it.block?.held }.orNull()?.also { held.write.holds = it }

    /**
     * T587: [tilesOf] and the whole tiles below the depth the name gives, of a block whose deeper zooms are there in part: an archive's edge. The file is
     * opened for it once in the process.
     */
    fun wholeIn(held: Held): BlockTiles =
        (held.write.holds ?: reading(held, asking = true) { it.block?.held }.orNull()?.also { held.write.holds = it } ?: BlockTiles()) - damagedTiles(held)

    /** T587: [tilesOf] and the tiles an archive's edge clipped, which its name does not tell: the file is opened. */
    fun thereIn(held: Held): BlockTiles = (reading(held, asking = true) { it.block?.there }.orNull() ?: BlockTiles()) - damagedTiles(held)

    private fun known(held: Held): BlockTiles? = held.named() ?: held.write.holds

    private fun damagedTiles(held: Held): BlockTiles =
        held.write.damaged.fold(BlockTiles()) { a, t -> if (BlockKey.of(held.layer, t.z, t.x, t.y) == held.key) a.plus(BlockTiles.index(held.key, t.z, t.x, t.y)) else a }

    /** T572a: what the file says of tile z/x/y without its bytes; null when it does not hold it. */
    fun info(held: Held, z: Int, x: Int, y: Int): BlockTileInfo? {
        val i = if (BlockKey.of(held.layer, z, x, y) == held.key) BlockTiles.index(held.key, z, x, y) else return null
        return if (tilesOf(held).has(i)) reading(held, asking = true) { it.block?.info(i) }.orNull() else null
    }

    /** T572a: the bytes of the files on the disk, the staged ones apart: a stopped download's, which nothing shows as saved. T585: [files], of the saved ones, those that an opened file brought, by its area. */
    class Bytes(val saved: Long, val staged: Long, val files: Map<String, Long> = emptyMap())

    val bytes: Bytes get() = synchronized(lock) { scan(); totals }

    /** [bytes] without waiting: nothing until the files are listed ([warm]). */
    @Volatile var totals = Bytes(0, 0)
        private set

    private fun count(held: Held, sign: Int) {
        val n = sign * held.bytes
        val owner = held.meta.owner?.takeIf { held.meta.origin == BlockOrigin.FILE && !held.staged }
        totals = totals.let {
            val files = if (owner == null) it.files else it.files + (owner to (it.files[owner] ?: 0L) + n)
            if (held.staged) Bytes(it.saved, it.staged + n, files) else Bytes(it.saved + n, it.staged, files)
        }
    }

    /**
     * T572a: the bytes [held] has of its tiles from zoom [from] to [to], without those in [but]: the file's own length when that is all of
     * them, else the tiles' without the file's index.
     */
    fun bytesOf(held: Held, from: Int = 0, to: Int = Int.MAX_VALUE, but: BlockTiles = BlockTiles()): Long {
        val key = held.key
        val tiles = tilesOf(held)
        var all = true
        var n = 0L
        val some = ArrayList<Int>()
        BlockTiles.forEach(key, key.holds) { z, x, y -> BlockTiles.index(key, z, x, y).let { i -> if (tiles.has(i)) if (z in from..to && !but.has(i)) some += i else all = false } }
        if (all) return held.bytes
        reading(held, asking = true) { o -> some.forEach { i -> n += o.block?.info(i)?.bytes?.toLong() ?: 0L } }
        return n
    }

    /**
     * T572a: lists the files and looks into the staged ones, so that no later question waits for it: a start's, on a thread of its own.
     * T573a: then what a kill left twice goes ([clearDoubles]). Once in the process: a later call only waits for the first.
     */
    fun warm(): Unit = synchronized(warming) {
        if (warmed) return
        val staged = synchronized(lock) { scan(); staging.values.flatten() }
        staged.forEach { tilesOf(it) }
        clearDoubles()
        warmed = true
    }

    /**
     * T573a: a write that was killed before what it replaces went, or whose folder could not be synced, leaves two files of a block. Of
     * two of one dataset from a source the older goes, once the newer is known to be on the disk and reads back whole, and only if it has
     * every tile that the older can still give. A staged file goes too when a saved one has the very tiles.
     *
     * Only what was there when the files were listed, and no block written since: a writer deletes what it replaces itself, when it
     * knows that it may.
     */
    private fun clearDoubles() {
        val many = synchronized(lock) { (blocks.keys + staging.keys).filter { blocks[it].orEmpty().size + staging[it].orEmpty().size > 1 } }
        for (c in many) {
            val files = synchronized(lock) { if (c in written) null else blocks[c].orEmpty() + staging[c].orEmpty() }.orEmpty().filter { it.meta.origin == BlockOrigin.SOURCE }
            val gone = HashSet<Held>()
            for (old in files) for (new in files) {
                if (old === new || old in gone || new in gone || old.meta.dataset != new.meta.dataset || new.staged && !old.staged || !replaces(new, old)) continue
                if (content(new) == null || !secured(new) || synchronized(lock) { c in written }) continue
                if (delete(old.id)) gone += old
            }
        }
    }

    /** Whether [new] has all of [old]: the later one of the two every tile, or a saved file the same tiles as a staged one of its copy. */
    private fun replaces(new: Held, old: Held): Boolean {
        val had = tilesOf(old)
        if ((had - tilesOf(new)).count != 0) return false
        val clock = clock()
        if (new.staged == old.staged || new.copyName != old.copyName) return compareValuesBy(new, old, { clock.date(it.fetchedAtMs) }, { it.id }) > 0
        val a = reading(new, asking = true) { it.block }.orNull() ?: return false
        val b = reading(old, asking = true) { it.block }.orNull() ?: return false
        return !a.differs(b)
    }

    fun trouble(): Trouble = synchronized(lock) {
        scan()
        val tiles = (blocks.values.flatten() + trunks + staging.values.flatten()).flatMap { h -> h.write.damaged.map { "${h.path}: $it" } }
        Trouble(newer.toList(), aside.toList(), suspects.map { "${path(it.file)}: ${it.why}" }, tiles, foreign, readErrors, folderSyncErrors)
    }

    /** Closes every file and lists the folder again, as another start would. */
    fun reload() {
        close()
        synchronized(lock) {
            for (m in listOf(blocks, staging)) m.clear()
            trunks.clear()
            totals = Bytes(0, 0)
            folders.clear()
            newer.clear()
            aside.clear()
            suspects.clear()
            written.clear()
            foreign = 0
            readErrors = 0
            folderSyncErrors = 0
            ready = false
            scan()
        }
    }

    /** The files open now. */
    val openFiles: Int get() = synchronized(open) { open.size }

    // ---- Reading ----

    /** Tile z/x/y of [held]. */
    fun tile(held: Held, z: Int, x: Int, y: Int): TileAnswer {
        settle()
        onRead?.invoke(held)
        val got = reading(held) { o ->
            try {
                o.trunk?.tile(z, x, y) ?: o.block?.let { b -> if (BlockKey.of(b.key.layer, z, x, y) == b.key) b.tile(BlockTiles.index(b.key, z, x, y)) else null }
            } catch (e: DamagedTileException) {
                val t = TileId(z, x, y)
                val new = synchronized(held.write) { (t !in held.write.damaged).also { held.write.damaged += t } }
                if (new) synchronized(lock) {
                    changes++
                    if (onChange != null && !held.isTrunkFile && !held.inTrunkFile && holds(held)) untold += Change(held.copyName, held.key, BlockTiles().plus(BlockTiles.index(held.key, z, x, y)) - beside(held), BlockTiles(), rewritten = false)
                }
                throw e
            }
        }
        return when (got) {
            is Got.Value -> got.value?.let { TileAnswer.Here(it) } ?: TileAnswer.NotHere
            Got.Damaged -> TileAnswer.Unreadable
            Got.Lost -> TileAnswer.NotHere
        }
    }

    /** Everything a block holds, each tile checked; null when any of it cannot be read. */
    fun content(held: Held): BlockContent? {
        settle()
        return reading(held) { o -> step(Step.READ_BACK, File(root, held.path)); o.block?.content() }.orDamage(held)
    }

    /** What was read; when it met a damaged tile, every damaged one of the block is noted. */
    private fun <T> Got<T>.orDamage(held: Held): T? {
        if (this === Got.Damaged && !held.isTrunkFile && !held.inTrunkFile) BlockTiles.forEach(held.key, held.key.holds) { z, x, y -> tile(held, z, x, y) }
        return orNull()
    }

    /** What the archive behind a trunk file said of itself, and its tiles ([TrunkFile.OpenTrunk]); null when [read] met damage. */
    fun <T : Any> trunkFile(held: Held, read: (TrunkFile.OpenTrunk) -> T?): T? {
        settle()
        return reading(held) { o -> o.trunk?.let(read) }.orNull()
    }

    /** What became of a read. */
    private sealed interface Got<out T> {
        class Value<T>(val value: T) : Got<T>
        data object Damaged : Got<Nothing>

        /** The file is no longer there. */
        data object Lost : Got<Nothing>
    }

    private fun <T> Got<T>.orNull(): T? = (this as? Got.Value)?.value

    private val open = LinkedHashMap<Write, Opened>(16, 0.75f, true)

    /** [read] of the open file of [held]. [asking]: only to say what is held, so a damaged file is noted and not moved. */
    private fun <T> reading(held: Held, asking: Boolean = false, read: (Opened) -> T): Got<T> {
        while (true) {
            val o = try {
                opened(held) ?: return Got.Lost
            } catch (e: DamagedBlockException) {
                damaged(held, e.message ?: "damaged", asking)
                tell()
                return if (asking) Got.Lost else Got.Damaged
            } catch (e: IOException) {
                return failed(held).also { tell() }
            }
            val got: Got<T>? = synchronized(o) {
                if (o.closed) null else try {
                    Got.Value(read(o))
                } catch (e: DamagedTileException) {
                    Got.Damaged
                } catch (e: NotRewritableException) {
                    Got.Damaged
                } catch (e: DamagedBlockException) {
                    close(held)
                    damaged(held, e.message ?: "damaged", asking)
                    Got.Damaged
                } catch (e: IOException) {
                    // An interrupted thread closes the channel under it: the next read opens the file again.
                    close(held)
                    failed(held)
                }
            }
            if (got != null) return got.also { if (it !is Got.Value) tell() }
        }
    }

    private fun opened(held: Held): Opened? {
        synchronized(open) { open[held.write] }?.let { return it }
        if (held.write.gone) return null
        val fresh = openFile(held)
        val out = ArrayList<Opened>()
        val used = synchronized(open) {
            val other = open[held.write]
            if (other != null || held.write.gone) other.also { out += fresh }
            else {
                open[held.write] = fresh
                val oldest = open.entries.iterator()
                while (open.size > maxOpen && oldest.hasNext()) {
                    out += oldest.next().value
                    oldest.remove()
                }
                fresh
            }
        }
        out.forEach { close(it) }
        return used
    }

    /** Opens and checks the file; one of a newer format under a name of this one is damaged: a later version says so in the name. */
    private fun openFile(held: Held): Opened = try {
        openChecked(held)
    } catch (e: NewerBlockException) {
        throw DamagedBlockException("format ${e.version} under a name of ${BlockFile.VERSION}")
    }

    private fun openChecked(held: Held): Opened {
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

    private fun close(held: Held) {
        synchronized(open) { open.remove(held.write) }?.let { close(it) }
    }

    /** Closes the open files; the store opens them again as they are read. */
    override fun close() {
        synchronized(open) { open.values.toList().also { open.clear() } }.forEach { close(it) }
    }

    /** After an error of the disk: a file that is no longer there is not held; one that is stays. */
    private fun failed(held: Held): Got<Nothing> = synchronized(lock) {
        if (!held.write.gone && File(root, held.path).exists()) {
            readErrors++
            Got.Damaged
        } else {
            forget(held)
            Got.Lost
        }
    }

    private fun damaged(held: Held, why: String, asking: Boolean) = synchronized(lock) {
        if (forget(held)) {
            val file = File(root, held.path)
            if (asking) suspects += Suspect(file, held.fileName(), held.layer, held.staged, why) else moveAside(file, "${held.path}: $why")
        }
    }

    /** Moves aside what a look at the listing found damaged, if it still is; one that reads now is held after all. */
    private fun settle() {
        val list = synchronized(lock) {
            scan()
            suspects.filter { !it.tried }.ifEmpty { return }.also { suspects.removeAll(it.toSet()) }
        }
        for (s in list) synchronized(lock) {
            try {
                remember(Held(folderOf(s.layer, s.staged, metaOf(s.file, s.name)), s.name, s.file.length(), clock = { clock() }))
            } catch (e: DamagedBlockException) {
                moveAside(s.file, "${path(s.file)}: ${e.message}")
            } catch (e: IOException) {
                if (s.file.exists()) {
                    readErrors++
                    s.tried = true
                    suspects += s
                }
            }
        }
        tell()
    }

    private fun path(f: File) = f.relativeTo(root).invariantSeparatorsPath

    private fun moveAside(file: File, what: String) {
        aside += what
        val dir = File(root, ASIDE).apply { mkdirs() }
        val base = path(file).replace('/', '_')
        val to = generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) base else "$base.$it") }.first { !it.exists() }
        // One that cannot be moved is not held either; the next start finds it again, and it fails again.
        runCatching { ReplaceFile.atomicRename(file, to) }
    }

    // ---- Writing ----

    /**
     * Writes [block] and only then deletes the copies [frees] names ([BlockCopy.id]: what `CommitAct.Commit` frees, and the
     * staged files the block was completed from). Throws an [IOException] when it cannot be written; nothing is lost then.
     * When the folder could not be synced they stay, and are in [copies] as before. The block's fetched-at is at least one
     * past the newest held of its delivery, whatever the phone's clock says: read it from the answer.
     *
     * T572a: [safe] is called with the new file once a power cut cannot take it back, before anything it replaces goes: only then
     * may the caller delete what it was made from. It is not called when the folder could not be synced; false keeps the copies.
     */
    fun commit(block: BlockContent, frees: Collection<String> = emptyList(), safe: (Held) -> Boolean = { true }): Held = telling { write(block, staged = false, newest = true).replacing(frees, safe) }

    /**
     * Keeps the tiles of a block a stop left unfinished. What was staged of the same delivery and is not in [block] is carried
     * over into the one file; another version's stays a file of its own, as does one a later app wrote. [safe] as [commit]'s. T573a: where
     * the source names no version, a file with older tiles in it is no newer than they are; what was staged before [since] stays a file of its
     * own, so that it does not make what a refresh got older than the refresh.
     */
    fun stage(block: BlockContent, safe: (Held) -> Boolean = { true }, since: Long = 0L): Held = telling {
        settle()
        val before = staged(block.key).filter { it.meta == block.meta && it.fetchedAtMs >= since }.mapNotNull { h -> reading(h) { it.block?.forRewrite(skipDamaged = true) }.orNull()?.let { h to it } }
        val kept = before.fold(emptyMap<Int, BlockTile>()) { newest, (_, older) -> older.tiles + newest }
        val at = if (block.meta.version.name == null && kept.keys.any { it !in block.tiles }) minOf(block.fetchedAtMs, before.minOf { it.first.fetchedAtMs }) else block.fetchedAtMs
        val merged = if (kept.isEmpty()) block else BlockContent(block.key, block.meta, at, kept + block.tiles, block.rank.takeIf { block.key.layer != BlockLayer.MAP })
        write(merged, staged = true, newest = true).replacing(before.map { it.first.id }, safe)
    }

    /**
     * Rewrites [held] without its levels under [depth] (`ReleaseAct.Cut`). Null, and the file stays whole, when a tile that
     * would be kept cannot be read or a later version wrote what this one cannot carry over. [safe] as [commit]'s, but where it
     * says false the shorter file goes and the answer is null.
     */
    fun cut(held: Held, depth: Int, safe: (Held) -> Boolean = { true }): Held? = telling {
        settle()
        val c = reading(held) { it.block?.forRewrite(depth) }.orDamage(held) ?: return@telling null
        var go = true
        val short = write(c.cut(depth), held.staged, newest = false).replacing(listOf(held.id)) { s -> safe(s).also { go = it } }
        if (go) short else null.also { delete(short.id) }
    }

    /** Runs [write] and tells of its changes, also when it fails. */
    private inline fun <T> telling(write: () -> T): T = try { write() } finally { tell() }

    /**
     * Writes the trunk file of [meta]: [fill] adds the tiles in the order of their ids ([TrunkFile.Writer]). Streamed, its
     * index in a second temporary file until the end (T584); an exception out of [fill] leaves nothing. One already held of [meta] stays until it is deleted.
     */
    fun writeTrunk(
        layer: BlockLayer, meta: BlockMeta, fetchedAtMs: Long, rank: Int = 0, archiveHeader: ByteArray? = null, archiveMetadata: ByteArray? = null,
        fill: (TrunkFile.Writer) -> Unit,
    ): Held = place(Folder(layer, false, meta), BlockName.trunk(rank, fetchedAtMs), newest = true) { tmp, at ->
        val index = File(tmp.path.removeSuffix(ReplaceFile.TMP_SUFFIX) + ".index" + ReplaceFile.TMP_SUFFIX)
        LIVE += index.absolutePath
        try {
            RandomAccessFile(index, "rw").use { i ->
                val spill = object : TrunkFile.IndexSpill {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = i.write(bytes, offset, length)
                    override fun read(at: Long, length: Int) = ByteArray(length).also { i.seek(at); i.readFully(it) }
                }
                RandomAccessFile(tmp, "rw").use { f ->
                    val out = java.io.BufferedOutputStream(FileOutputStream(f.fd), 1 shl 16)
                    val w = TrunkFile.Writer({ b, from, n -> out.write(b, from, n) }, layer, meta, at, rank, spill)
                    fill(w)
                    val header = w.finish(archiveHeader, archiveMetadata)
                    out.flush()
                    f.seek(0)
                    f.write(header)
                }
            }
        } finally {
            index.delete()
            LIVE -= index.absolutePath
        }
    }.first

    private fun write(b: BlockContent, staged: Boolean, newest: Boolean): Pair<Held, Boolean> {
        val folder = Folder(b.key.layer, staged, b.meta)
        val before = if (onChange == null) emptyList() else files(b.key).filter { it.copyName == folder.copyName }.onEach { tilesOf(it) }
            .mapNotNull { h -> reading(h, asking = true) { it.block }.orNull() }
        return place(folder, BlockName(b.key.z, b.key.x, b.key.y, b.depth, b.rank, b.fetchedAtMs), newest, b.held) { tmp, at ->
            val bytes = BlockFile.encode(b.at(at))
            FileOutputStream(tmp).use { it.write(bytes) }
            step(Step.WRITE, tmp)
        }.also { (new, _) ->
            val now = if (before.isEmpty()) null else reading(new, asking = true) { it.block }.orNull()
            if (now != null && before.any { was -> now.differs(was) }) synchronized(lock) { untold += Change(new.copyName, new.key, BlockTiles(), BlockTiles(), rewritten = true) }
        }
    }

    /** Whether a tile both have is not the same: told from the two indexes. */
    private fun OpenBlock.differs(o: OpenBlock): Boolean {
        for (i in 0 until BlockTiles.whole(key, key.holds).count) {
            val a = info(i) ?: continue
            val b = o.info(i) ?: continue
            if (a.crc != b.crc || a.bytes != b.bytes || a.schema != b.schema) return true
        }
        return false
    }

    /** The new file; those it replaces go only when its name is known to be on the disk. */
    private fun Pair<Held, Boolean>.replacing(ids: Collection<String>, safe: (Held) -> Boolean): Held = also { (new, synced) ->
        onPlaced?.invoke(new.key)
        if (synced && safe(new)) delete(ids - new.id)
    }.first

    /**
     * A name no file has or is getting: [name] at its time, or later by as little as it takes ([newest]: past every held one of
     * the same block and delivery). T573a: past none whose date is no date, or the new one would have none either.
     */
    private fun claim(folder: Folder, name: BlockName, newest: Boolean): BlockName = synchronized(lock) {
        val same = if (name.trunkFile) trunks else (if (folder.staged) staging else blocks)[code(BlockKey(folder.layer, name.z, name.x, name.y))].orEmpty()
        val clock = clock()
        if (!name.trunkFile) written += code(BlockKey(folder.layer, name.z, name.x, name.y))
        val last = if (newest) same.filter { it.layer == folder.layer && it.meta == folder.meta && !clock.isAhead(it.fetchedAtMs) }.maxOfOrNull { it.fetchedAtMs } else null
        var n = if (last != null && last >= name.fetchedAtMs) name.copy(fetchedAtMs = last + 1) else name
        while ("${folder.path}/$n" in inFlight || File(root, "${folder.path}/$n").exists()) n = n.copy(fetchedAtMs = n.fetchedAtMs + 1)
        inFlight += "${folder.path}/$n"
        n
    }

    /** Temporary name, sync, rename, the folder's sync: the new file, held from the rename on, and whether that sync succeeded. */
    private fun place(f: Folder, wish: BlockName, newest: Boolean, holds: BlockTiles? = null, write: (File, Long) -> Unit): Pair<Held, Boolean> {
        settle()
        val folder = folderOf(f.layer, f.staged, f.meta)
        val dir = File(root, folder.path)
        val fresh = !dir.isDirectory
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("${folder.path} could not be made")
        val name = claim(folder, wish, newest)
        val target = File(dir, name.toString())
        val part = File(dir, "$name.${COUNT.getAndIncrement()}${ReplaceFile.TMP_SUFFIX}")
        val held: Held
        LIVE += part.absolutePath
        try {
            write(part, name.fetchedAtMs)
            held = Held(folder, name, part.length(), clock = { clock() }).also { it.write.holds = holds }
            step(Step.SYNC, part)
            ReplaceFile.replace(part, target) { from, to ->
                synchronized(lock) {
                    rename(from, to)
                    folders.getOrPut(folder.path) { folder }
                    remember(held)
                }
            }
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            LIVE -= part.absolutePath
            synchronized(lock) { inFlight -= "${folder.path}/$name" }
        }
        // The rename stands whatever the folder's sync says: a power cut may undo it, never tear it.
        var synced = sync(dir)
        var up = dir
        while (fresh && up != root.parentFile) {
            up = up.parentFile ?: break
            synced = sync(up) && synced
        }
        return held to synced
    }

    /** T572a: whether the name of [held] is on the disk now, so that a power cut cannot take it back: its folders are synced again. */
    fun secured(held: Held): Boolean = !held.write.gone && generateSequence(File(root, held.path).parentFile) { d -> d.parentFile.takeIf { d != root.parentFile } }.all { sync(it) }

    /** T587: [secured] of every one of [held], each folder synced once. False too for none at all: then there is nothing to rely on. */
    fun secured(held: Collection<Held>): Boolean = held.isNotEmpty() && held.none { it.write.gone } &&
        held.flatMapTo(LinkedHashSet()) { h -> generateSequence(File(root, h.path).parentFile) { d -> d.parentFile.takeIf { d != root.parentFile } }.toList() }.all { sync(it) }

    /** T587: whether the names in the folder [dir], which need not be the store's, are on the disk now. */
    fun securedNames(dir: File): Boolean = sync(dir)

    private fun sync(dir: File): Boolean = try {
        syncFolder(dir)
        true
    } catch (e: IOException) {
        synchronized(lock) { folderSyncErrors++ }
        false
    }

    /**
     * Deletes the file [id] names; false when it is not held, cannot be deleted, or is one tile of a trunk file, which goes
     * only as a whole (the id of the file itself, from [all]).
     */
    fun delete(id: String): Boolean = delete(listOf(id)).isNotEmpty()

    /** As [delete], many at once: each folder is synced once, after its last. The ids that are gone. */
    fun delete(ids: Collection<String>): Set<String> {
        val gone = LinkedHashSet<String>()
        val dirs = LinkedHashSet<File>()
        for (id in ids) {
            val held = find(id) ?: continue
            if (onChange != null && !held.isTrunkFile && !held.inTrunkFile) files(held.key).filter { it.copyName == held.copyName }.forEach { tilesOf(it) } // T572a: known before it goes
            // From here no read opens it; one under way ends before the close.
            held.write.gone = true
            close(held)
            val file = File(root, held.path)
            synchronized(lock) {
                // Only the very file that was found: not one another call has deleted or written since.
                if (holds(held) && (deletes(file) || !file.exists())) {
                    forget(held)
                    gone += id
                    dirs += file.parentFile!!
                } else {
                    held.write.gone = false
                    changes++ // who found it gone looks again
                }
            }
        }
        dirs.forEach { sync(it) }
        tell()
        return gone
    }

    private fun deletes(file: File): Boolean = try {
        step(Step.DELETE, file)
        file.delete()
    } catch (e: IOException) {
        false
    }

    private fun find(id: String): Held? = synchronized(lock) {
        scan()
        val name = BlockName.parse(id.substringAfterLast('/')) ?: return null
        val folder = folders[id.substringBeforeLast('/')] ?: return null
        val among = if (name.trunkFile) trunks else (if (folder.staged) staging else blocks)[code(BlockKey(folder.layer, name.z, name.x, name.y))].orEmpty()
        among.firstOrNull { it.id == id }
    }

    // ---- The index of what is held: under [lock] ----

    private fun placeOf(held: Held) = if (held.staged) staging else blocks

    private fun folderOf(layer: BlockLayer, staged: Boolean, meta: BlockMeta): Folder = synchronized(lock) {
        Folder(layer, staged, meta).let { folders.getOrPut(it.path) { it } }
    }

    private fun remember(held: Held) {
        changes++
        count(held, 1)
        if (held.isTrunkFile) trunks += held else noting(held) { placeOf(held).let { m -> code(held.key).let { m[it] = m[it].orEmpty() + held } } }
    }

    /**
     * T572a: [change] of the listing by [held], kept for [tell]. No file is opened under the lock: one whose tiles are not known (it
     * could not be read) counts as holding all of them when it goes, and as none beside another.
     */
    private fun <T> noting(held: Held, change: () -> T): T {
        if (onChange == null || scanning) return change()
        fun listed() = placeOf(held)[code(held.key)].orEmpty().any { it.write === held.write }
        val was = listed()
        return change().also {
            val now = listed()
            if (was != now) {
                val only = (known(held) ?: BlockTiles.whole(held.key, held.key.holds)) - beside(held)
                untold += Change(held.copyName, held.key, if (now) BlockTiles() else only, if (now) only else BlockTiles(), rewritten = false)
            }
        }
    }

    /** Under [lock]: the tiles of [held]'s copy that the other files of its block are known to hold. */
    private fun beside(held: Held): BlockTiles = (blocks[code(held.key)].orEmpty() + staging[code(held.key)].orEmpty())
        .filter { it.write !== held.write && it.copyName == held.copyName }.fold(BlockTiles()) { a, h -> a + ((known(h) ?: BlockTiles()) - damagedTiles(h)) }

    /** Tells [onChange] what changed, one [Change] a copy and block; never under the lock. */
    private fun tell() {
        if (Thread.holdsLock(lock)) return
        val list = synchronized(lock) { if (untold.isEmpty()) return else untold.toList().also { untold.clear() } }
        val f = onChange ?: return
        for (of in list.groupBy { it.copy to it.key }.values) f(
            of.reduce { a, b -> Change(a.copy, a.key, (a.gone - b.came) + b.gone, (a.came - b.gone) + b.came, a.rewritten || b.rewritten) },
        )
    }

    private fun holds(held: Held): Boolean =
        (if (held.isTrunkFile || held.inTrunkFile) trunks else placeOf(held)[code(held.key)].orEmpty()).any { it.write === held.write }

    /** Whether that very file was held; it is not after. */
    private fun forget(held: Held): Boolean = (if (held.isTrunkFile || held.inTrunkFile) trunks.firstOrNull { it.write === held.write }?.also { trunks -= it } else held.takeIf { noting(held) { take(held) } })
        ?.also { changes++; count(it, -1) } != null

    private fun take(held: Held): Boolean {
        val m = placeOf(held)
        val k = code(held.key)
        val rest = m[k].orEmpty().filterNot { it.write === held.write }
        val was = rest.size < m[k].orEmpty().size
        if (rest.isEmpty()) m.remove(k) else m[k] = rest
        return was
    }

    private fun scan() {
        if (ready) return
        val t0 = System.nanoTime()
        listingFrom = t0
        ready = true
        scanning = true
        File(root, ASIDE).listFiles().orEmpty().sorted().forEach { aside += "$ASIDE/${it.name}" }
        for (staged in listOf(false, true)) for (layer in BlockLayer.entries) {
            val base = File(if (staged) File(root, STAGING) else root, layer.route)
            for (dir in base.listFiles { f -> f.isDirectory }.orEmpty().sorted()) scan(dir, layer, staged)
        }
        scanning = false
        val t1 = System.nanoTime()
        scanMs = (t1 - t0) / 1_000_000
        listingTo = t1
    }

    private fun scan(dir: File, layer: BlockLayer, staged: Boolean) {
        val names = ArrayList<Pair<File, BlockName>>()
        for (f in dir.listFiles().orEmpty()) {
            val version = BlockName.version(f.name)
            val name = BlockName.parse(f.name)
            when {
                // A write that was stopped, unless it is one under way in this process.
                f.name.endsWith(ReplaceFile.TMP_SUFFIX) -> if (f.absolutePath !in LIVE) f.delete()
                name != null && (name.trunkFile || valid(layer, name)) -> names += f to name
                version != null && version > BlockFile.VERSION -> newer += path(f)
                else -> foreign++
            }
        }
        // What the folder shares, from the first file that can be read; the ones before it are damaged.
        var folder: Folder? = null
        for ((f, name) in names) {
            if (folder == null) try {
                folder = folderOf(layer, staged, metaOf(f, name))
            } catch (e: DamagedBlockException) {
                suspects += Suspect(f, name, layer, staged, e.message ?: "damaged")
            } catch (e: IOException) {
                readErrors++
                suspects += Suspect(f, name, layer, staged, "could not be read") // looked at again, and moved only if damaged
            }
            folder?.let { remember(Held(it, name, f.length(), clock = { clock() })) }
        }
    }

    private fun valid(layer: BlockLayer, n: BlockName) = runCatching { BlockKey(layer, n.z, n.x, n.y) }.isSuccess

    /** The record of [f], checked against its folder's name. */
    private fun metaOf(f: File, name: BlockName): BlockMeta = try {
        FileRangeSource(f).use { s ->
            val meta = if (name.trunkFile) TrunkFile.open(s, s.size).meta else BlockFile.open(s, s.size).meta
            if (meta.id != f.parentFile?.name) throw DamagedBlockException("not this folder's")
            meta
        }
    } catch (e: NewerBlockException) {
        throw DamagedBlockException("format ${e.version} under a name of ${BlockFile.VERSION}")
    }

    companion object {
        /** Files held open at once: a screen of tiles lies in a handful of blocks; the process has about 1,000 descriptors. */
        const val MAX_OPEN = 32

        /** T612: [waits] kept. */
        const val WAITS_KEPT = 32
        const val STAGING = "staging"
        const val ASIDE = "aside"

        /** The store's folder in the app's `no_backup/`. */
        const val DIR = "blocks"

        private val STORES = HashMap<String, BlockStore>()

        /** The one store of [root] in this process. */
        fun of(root: File): BlockStore = synchronized(STORES) { STORES.getOrPut(root.canonicalPath) { BlockStore(root.canonicalFile) } }

        /** The temporary files being written, by any store of the process. */
        private val LIVE: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val COUNT = AtomicLong()

        /** A folder's entries on the disk. Windows, where the unit tests run, has no such call. */
        fun syncFolder(dir: File) {
            if (File.separatorChar == '\\') return
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
