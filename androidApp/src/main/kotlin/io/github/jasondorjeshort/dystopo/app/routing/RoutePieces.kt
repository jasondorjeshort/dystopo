package io.github.jasondorjeshort.dystopo.app.routing

import android.os.Environment
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.filled
import io.github.jasondorjeshort.dystopo.app.hash
import io.github.jasondorjeshort.dystopo.app.online.ConnectFailed
import io.github.jasondorjeshort.dystopo.app.online.HeapGuard
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import io.github.jasondorjeshort.dystopo.app.online.PieceGet
import io.github.jasondorjeshort.dystopo.app.online.UrlConnectionPieceGet
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceCut
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.lang.ref.SoftReference
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** One map block's square at z11 ([PartitionedGraphBuild.ZOOM]). */
data class Square(val x: Int, val y: Int) {
    override fun toString() = "${PartitionedGraphBuild.ZOOM}/$x/$y"
}

/** Reads part of [file], opened and closed for each read; empty where the file is gone or ends. */
internal fun readRange(file: File, offset: Long, length: Int): ByteArray = try {
    RandomAccessFile(file, "r").use { f ->
        val n = minOf(length.toLong(), (f.length() - offset).coerceAtLeast(0)).toInt()
        ByteArray(n).also { f.seek(offset); f.readFully(it) }
    }
} catch (_: IOException) {
    ByteArray(0)
}

/**
 * T578a (ADR 0089 item 11): the routing pieces on storage, one file a map block and key: `<x>-<y>-<key>.idx`, a graph file
 * ([GraphTileFile]) of the one square, its fingerprint the key ([PieceKey]: what it was built from). Whoever holds the block, an
 * area or an offline map, uses the same file.
 *
 * A piece is written beside its place, forced to the disk, renamed and read back, so a kill at any moment leaves whole pieces and
 * at most one `.part`, deleted at the next start. [STAMPS] remembers which key the tiles of a block had under a stamp (what
 * [SquareTiles.stamp] tells cheaply), a line each, appended: without it the tiles are read and hashed again, no piece is built.
 *
 * A block keeps the last [KEEP] keys used, so a map switched off and on again costs no build. Thread-safe; reads no tile.
 *
 * T578b: a block whose piece is not current is built at its next use, but for one only an automatic refresh changed: that waits until
 * the piece it has is a day old ([hold], [waits]), so no area is built more than once a day for changes nobody asked for. The mark
 * says which stamp waits; without it (lost, another stamp since, a piece from the last release) nothing waits.
 */
class PieceStore(val dir: File, private val forget: (GraphTileArchive) -> Unit = {}) {
    /** A piece's file and the open [graph] over it, the same object as long as the file stands ([PieceFile]). */
    class Piece internal constructor(val square: Square, val key: String, val path: File) {
        internal val length = path.length()
        internal val modified = path.lastModified()
        val graph = PieceFile(square.x, square.y) { offset, n -> readRange(path, offset, n) }

        /** The file is the one this object opened: neither gone nor replaced since. */
        val stands: Boolean get() = path.length() == length && path.lastModified() == modified && path.isFile
    }

    private val pieces = HashMap<Square, LinkedHashMap<String, Piece>>() // least recently used first
    private val stamps = HashMap<Square, LinkedHashMap<String, String>>()
    private var loaded = false

    /** T578b: goes on with each piece that comes or goes and each block read: two equal ones, the same pieces ([RoutePlanner.standing]). */
    @Volatile var changes = 0L
        private set
    private val writing = Any() // one writer: an area's and a map's work may take over the same block at once

    private fun load() {
        if (loaded) return
        loaded = true
        for (f in dir.listFiles().orEmpty().sortedBy { it.lastModified() }) {
            if (f.name.endsWith(PART)) { f.delete(); continue }
            val m = NAME.matchEntire(f.name) ?: continue
            val s = Square(m.groupValues[1].toInt(), m.groupValues[2].toInt())
            pieces.getOrPut(s) { LinkedHashMap() }[m.groupValues[3]] = Piece(s, m.groupValues[3], f)
        }
        val file = File(dir, STAMPS)
        val lines = runCatching { if (file.isFile) file.readText().split('\n') else emptyList() }.getOrDefault(emptyList())
        for (l in lines.dropLast(1)) { // the last has no line's end: a kill cut it, or it is empty
            val p = l.split(' ')
            val x = p.getOrNull(0)?.toIntOrNull(); val y = p.getOrNull(1)?.toIntOrNull()
            if (p.size == 4 && x != null && y != null) note(Square(x, y), p[2], p[3])
        }
        val kept = stamps.values.sumOf { it.size }
        if (lines.size > 2 * kept + 64 || lines.lastOrNull().orEmpty().isNotEmpty()) rewrite()
    }

    private fun note(s: Square, stamp: String, key: String) {
        val m = stamps.getOrPut(s) { LinkedHashMap() }
        m.remove(stamp)
        m[stamp] = key
        while (m.size > KEEP_STAMPS) m.remove(m.keys.first())
    }

    /** How often [STAMPS] was written whole. */
    internal var rewrites = 0
        private set

    private fun rewrite() {
        rewrites++
        runCatching {
            dir.mkdirs()
            ReplaceFile.write(File(dir, STAMPS), stamps.entries.joinToString("") { (s, m) -> m.entries.joinToString("") { (stamp, key) -> "${s.x} ${s.y} $stamp $key\n" } })
        }
    }

    /** The key block [s] had under [stamp], or null when it was not read under it. */
    @Synchronized
    fun keyAt(s: Square, stamp: String): String? { load(); return stamps[s]?.get(stamp) }

    /** Remembers that block [s] has [key] under [stamp]. */
    @Synchronized
    fun know(s: Square, stamp: String, key: String) {
        load()
        if (stamps[s]?.get(stamp) == key) return
        note(s, stamp, key)
        changes++
        runCatching { dir.mkdirs(); File(dir, STAMPS).appendText("${s.x} ${s.y} $stamp $key\n") }
    }

    /**
     * The piece of [s] with [key]; null when there is none. One whose file went or was replaced under it is opened anew, as another
     * object, and deleted when it is not the piece its name says; so is one a route found damaged ([distrust]).
     */
    @Synchronized
    fun get(s: Square, key: String): Piece? {
        load()
        val m = pieces[s] ?: return null
        var p = m.remove(key) ?: return null
        if (!p.stands || p.graph.error != null) {
            changes++
            p.graph.archive?.let(forget)
            if (!p.path.isFile) return null
            p = Piece(s, key, p.path)
            if (fault(p) != null) { p.path.delete(); return null }
        }
        m[key] = p
        return p
    }

    /** T578b: [s]'s tiles are named [stamp] since an automatic refresh: its build waits ([waits]). Nothing for a block without a piece, or one read under [stamp]. */
    @Synchronized
    fun hold(s: Square, stamp: String) { load(); if (keyAt(s, stamp) == null && has(s)) know(s, stamp, WAITS) }

    /** T578b: whether some build found nothing in [s] to build from ([PieceRun.NONE]), under whatever stamp. */
    @Synchronized
    fun empty(s: Square): Boolean { load(); return stamps[s]?.containsValue(PieceRun.NONE) == true }

    /** T578b: [squares] wait no longer: the user asked for an update of what holds them. The file is written once. */
    @Synchronized
    fun release(squares: Collection<Square>) {
        load()
        if (squares.count { s -> stamps[s]?.values?.removeAll { it == WAITS } == true } > 0) rewrite()
    }

    /** T578b: the blocks with a mark that holds them back ([hold]); [now]: only those whose tiles have not been read since. */
    @Synchronized
    fun waiting(now: Boolean = false): Set<Square> { load(); return stamps.filterValues { m -> if (now) m.values.lastOrNull() == WAITS else WAITS in m.values }.keys.toSet() }

    /**
     * T578b: whether [s], whose tiles are named [stamp], waits at [now] (wall clock) for its piece to be a day old: held back, or
     * [changing] under an automatic refresh now. A piece dated in the future waits for nothing.
     */
    @Synchronized
    fun waits(s: Square, stamp: String, now: Long, changing: Boolean = false): Boolean {
        val key = keyAt(s, stamp)
        if (key != WAITS && !(changing && key == null)) return false
        val built = pieces[s]?.values?.maxOfOrNull { it.modified } ?: return false
        return now - built in 0 until WAIT_MS
    }

    /** The piece of [s] used last, whatever its key; null without one that stands. */
    fun last(s: Square): Piece? = keys(s).asReversed().firstNotNullOfOrNull { get(s, it) }

    /** [get] of the key known for [stamp]. */
    fun current(s: Square, stamp: String): Piece? = keyAt(s, stamp)?.let { get(s, it) }

    /** Why [p]'s file is not a whole piece of its name, or null: read from the disk, its roads too. */
    private fun fault(p: Piece): String? = fault(p.square, p.key, p.path.length()) { o, n -> readRange(p.path, o, n) }

    /** Puts [bytes] in place as [s]'s piece of [key] and reads it back; throws an [IOException] when it is not there whole. */
    fun put(s: Square, key: String, bytes: ByteArray): Piece = synchronized(writing) {
        get(s, key)?.let { return it } // another holder of the block put it there meanwhile
        dir.mkdirs()
        val file = File(dir, "${s.x}-${s.y}-$key.idx")
        val part = File(dir, file.name + PART)
        part.writeBytes(bytes)
        ReplaceFile.replace(part, file)
        val p = Piece(s, key, file)
        fault(p)?.let { why -> file.delete(); throw IOException("the routing piece of $s was not saved whole: $why") }
        synchronized(this) {
            val m = pieces.getOrPut(s) { LinkedHashMap() }
            m.remove(key)?.graph?.archive?.let(forget)
            m[key] = p
            changes++
        }
        p
    }

    /** Reads the piece of [s] with [key] again from the disk (a route found it damaged): deleted unless it is whole after all, and then it answers again (T578d). */
    @Synchronized
    fun distrust(s: Square, key: String) {
        val p = pieces[s]?.get(key) ?: return
        val whole = fault(p) == null
        p.graph.archive?.let(forget)
        if (whole) return
        pieces[s]?.remove(key)
        changes++
        p.path.delete()
    }

    /** Deletes [s]'s pieces but the last [KEEP] used. A route that still reads one of them meets a hole there. */
    @Synchronized
    fun trim(s: Square) {
        val m = pieces[s] ?: return
        while (m.size > KEEP) drop(m, m.keys.first())
    }

    private fun drop(m: LinkedHashMap<String, Piece>, key: String) {
        val p = m.remove(key) ?: return
        changes++
        p.graph.archive?.let(forget)
        p.path.delete()
    }

    /** Deletes every piece of [s]; true when there was one. */
    @Synchronized
    fun remove(s: Square): Boolean {
        load()
        val m = pieces.remove(s)
        m?.keys?.toList()?.forEach { drop(m, it) }
        if (stamps.remove(s) != null) rewrite()
        return m != null
    }

    /** The blocks with a piece. */
    @Synchronized
    fun squares(): Set<Square> { load(); return pieces.filterValues { it.isNotEmpty() }.keys.toSet() }

    @Synchronized
    fun keys(s: Square): List<String> { load(); return pieces[s]?.keys?.toList().orEmpty() }

    @Synchronized
    fun has(s: Square): Boolean { load(); return !pieces[s].isNullOrEmpty() }

    /** Every piece's file length, for the storage row. */
    @Synchronized
    fun bytes(): Long { load(); return pieces.values.sumOf { m -> m.values.sumOf { it.length } } }

    @Synchronized
    fun count(): Int { load(); return pieces.values.sumOf { it.size } }

    companion object {
        private fun fault(s: Square, key: String, length: Long, read: (Long, Int) -> ByteArray): String? = try {
            val a = PieceFile(s.x, s.y, read).let { it.archive ?: return it.error }
            if (a.source.fingerprint != key) "another piece's key" else if (a.fileBytes != length) "its length" else { a.tile(s.x, s.y); null }
        } catch (e: IllegalArgumentException) {
            e.message ?: e.toString()
        }

        /** T583a: why [bytes], as a server sent them, are not the whole piece of [s] with [key], or null. */
        fun fault(s: Square, key: String, bytes: ByteArray): String? = try {
            fault(s, key, bytes.size.toLong()) { o, n -> bytes.copyOfRange(o.coerceIn(0L, bytes.size.toLong()).toInt(), (o + n).coerceIn(0L, bytes.size.toLong()).toInt()) }
        } catch (e: RuntimeException) {
            e.toString()
        }

        const val STAMPS = "stamps.txt"
        private const val PART = ".part"
        private val NAME = Regex("""^(\d+)-(\d+)-(p\d+-[0-9a-f]{32})\.idx$""")

        /** T578b: kept as the key of a stamp whose build waits ([hold]); no piece has it. */
        const val WAITS = "waits"

        /** T578b: how old a block's piece is before a change nobody asked for builds it again. */
        const val WAIT_MS = 86_400_000L

        /** Keys kept a block: the one in use and the one before it. */
        const val KEEP = 2

        /** Stamps remembered a block: of its picks with a map on and off, and of the old graphs it was adopted from. */
        const val KEEP_STAMPS = 6
    }
}

/**
 * T578b: tells the changes an automatic refresh alone made, which wait ([PieceStore.hold]), from the user's own, which are due at once:
 * a download or Update tapped, a map switched, installed or deleted. [blocksOf] an area's blocks, [stamps] the stamps as they are when
 * it is called, [order] one thread: what ends and opens anew is taken in the order it happened.
 *
 * A refresh notes a block's stamp as it comes to its first tile ([reached]), so it waits for no other block's. It holds back only a
 * block whose piece was current then (or waited already) and whose stamp it changed. A block the user's act changed while it runs is
 * nobody else's, whether the refresh has come to it or not ([Run.freed]).
 */
class RefreshMarks(
    private val store: PieceStore, private val order: ExecutorService, private val stamps: () -> (Square) -> String?, private val blocksOf: (String) -> Collection<Square>,
    private val failed: (Exception) -> Unit = {},
) {
    /** One automatic refresh of area [id], from its start until its marks are written. */
    private inner class Run(id: String) {
        val blocks: Set<Square> by lazy { blocksOf(id).toSet() }

        /** The blocks that waited already as it began: what it takes away at its end changes some it never came to. */
        val waited: Set<Square> = store.waiting(now = true)

        /** The blocks it may hold back, by their stamp as it came to them. */
        val before = ConcurrentHashMap<Square, String>()
        val seen = ConcurrentHashMap<Square, Boolean>()

        /** What the user's acts changed since it began. */
        val freed = java.util.concurrent.CopyOnWriteArrayList<(Square) -> Boolean>()
        fun free(s: Square) = freed.any { it(s) }

        /** What it may hold back: noted, or waiting from before. */
        fun has(s: Square) = before.containsKey(s) || s in waited && !free(s) && s in blocks
    }

    /** The refresh at work, and before it those whose marks are being written. */
    private val runs = java.util.concurrent.CopyOnWriteArrayList<Run>()
    @Volatile private var now: Run? = null

    /** A fault leaves blocks unmarked, so due; it is told to [failed]. */
    private fun later(work: () -> Unit): Future<*> = order.submit(Runnable { try { work() } catch (e: Exception) { failed(e) } })

    /** A download of area [id] begins, or its removal; [auto]: by a refresh nobody asked for. Reads no stamp. */
    fun began(id: String, auto: Boolean): Future<*>? {
        if (!auto) return changed(blocksOf(id).toSet())
        now = Run(id).also { runs += it }
        return null
    }

    /** The user's own act changes tiles of [blocks]. */
    fun changed(blocks: Set<Square>): Future<*> = free { s -> s in blocks }

    /** The refresh at work comes to a tile of [s], which has not changed yet: any thread, and the stamp is read once. */
    fun reached(s: Square) {
        val r = now ?: return
        if (r.seen.containsKey(s) || s !in r.blocks) return
        r.seen.computeIfAbsent(s) { // another tile of the block waits here until it is noted
            try {
                stamps()(s)?.let { stamp ->
                    if (store.current(s, stamp) != null || store.keyAt(s, stamp) == PieceStore.WAITS || runs.any { it !== r && it.has(s) }) r.before[s] = stamp
                    if (r.free(s)) r.before.remove(s)
                }
            } catch (e: Exception) { failed(e) }
            true
        }
    }

    /** It ended, however it did. */
    fun ended(id: String, auto: Boolean): Future<*>? {
        if (!auto) return began(id, auto = false)
        val r = now ?: return null
        now = null
        return later {
            try {
                val stamp = stamps()
                for ((s, was) in r.before) stamp(s)?.let { if (it != was) store.hold(s, it) }
                for (s in r.waited) if (r.has(s) && !r.before.containsKey(s)) stamp(s)?.let { store.hold(s, it) }
            } finally { runs -= r }
        }
    }

    /** The maps over [boxes] (west, south, east, north) were switched on or off, installed, replaced or deleted. */
    fun reopened(boxes: List<DoubleArray>): Future<*>? {
        if (boxes.isEmpty()) return null
        return free { s -> RoutePieces.orphans(setOf(s), boxes).isEmpty() }
    }

    /** What the user's act changes is due, now and when a refresh at work ends. */
    private fun free(mine: (Square) -> Boolean): Future<*> {
        fun off() = runs.forEach { r -> r.freed += mine; r.before.keys.removeAll(r.before.keys.filter(mine).toSet()) }
        off()
        return later {
            off()
            store.release(store.waiting().filter(mine))
        }
    }

    /** Whether an automatic refresh may have changed [s] and has not marked it yet. */
    fun changing(s: Square): Boolean = runs.any { it.has(s) }

    companion object {
        /**
         * Pure (`RoutePiecesTest`): the boxes of the maps that are in one of [was] and [now] and not in the other, each a map file's name
         * of its content ([PackSet.Region.osmId]) with its box.
         */
        fun changed(was: List<Pair<String, DoubleArray>>, now: List<Pair<String, DoubleArray>>): List<DoubleArray> {
            val a = was.map { it.first }.toSet()
            val b = now.map { it.first }.toSet()
            return (was.filter { it.first !in b } + now.filter { it.first !in a }).map { it.second }
        }

        /** Pure (`RoutePiecesTest`): the blocks whose stamp a tile of [layer] may change ([PickedTiles.stamp]): none for one shallower than any piece reads. */
        fun under(layer: BlockLayer, z: Int, x: Int, y: Int): List<Square> {
            val up = z - PartitionedGraphBuild.ZOOM
            if (up >= 0) return listOf(Square(x shr up, y shr up))
            if (layer != BlockLayer.ELEVATION || z < PickedTiles.LEAST_HEIGHT_ZOOM) return emptyList()
            return (0 until (1 shl -2 * up)).map { i -> Square((x shl -up) + i % (1 shl -up), (y shl -up) + i / (1 shl -up)) }
        }
    }
}

/**
 * The tiles one block's piece is built from, as a source reads them: map tiles at [z], heights at [heightZoom], each by its hash,
 * and [key] over them. [openMapTiles]: some tile is of the public schema; those of the outdoors one among them are [outdoors], as each
 * tile is read under its own: an outdoors tile's `access` is about walking, a public one's closes the road to cars too.
 * The tiles' bytes are not kept (a dense block has tens of MB): a build reads them again.
 */
class SquareTiles(
    val square: Square, val z: Int, val map: Set<Pair<Int, Int>>, val heightZoom: Int, val heights: Set<Pair<Int, Int>>,
    val openMapTiles: Boolean, val drive: Boolean, val key: String, val outdoors: Set<Pair<Int, Int>> = emptySet(),
) {
    val ids: List<Long> get() = map.map { (x, y) -> TileIds.fromZxy(z, x, y) }

    /** T583a: the copies ([HeldTile.copy]) the tiles the key names are of; empty where nobody said. */
    var copies: Set<String> = emptySet()
        internal set

    /** Where the tiles of a block come from. */
    interface Source {
        /** The block's tiles, hashed; null when no map tile is held there. */
        fun tiles(s: Square): SquareTiles?
        fun mapTile(z: Int, x: Int, y: Int): ByteArray?
        fun height(z: Int, x: Int, y: Int): ByteArray?
    }

    companion object {
        /** The zooms a block's map tiles are read at, the deepest first. */
        val ZOOMS = RoutingGraphBuilder.MAX_ZOOM downTo PartitionedGraphBuild.ZOOM

        /**
         * The key and what it names, called as the server calls it (`docs/SERVER.md`, Ready routing pieces): [mapHash] and
         * [heightHash] null for a tile that is not held or is empty, [heightMax] the deepest zoom any height is held at (null: none).
         */
        fun of(
            s: Square, z: Int, mapHash: (x: Int, y: Int) -> ByteArray?, heightMax: Int?, heightHash: (z: Int, x: Int, y: Int) -> ByteArray?,
            openMapTiles: (x: Int, y: Int) -> Boolean, drive: () -> Boolean,
        ): SquareTiles? {
            val map = LinkedHashMap<Pair<Int, Int>, ByteArray>()
            for ((x, y) in PieceKey.tiles(s.x, s.y, z)) mapHash(x, y)?.let { map[x to y] = it }
            if (map.isEmpty()) return null
            val seen = HashMap<Triple<Int, Int, Int>, ByteArray?>()
            fun height(hz: Int, x: Int, y: Int) = seen.getOrPut(Triple(hz, x, y)) { heightHash(hz, x, y) }
            val hz = PieceKey.heightZoom(s.x, s.y, heightMax) { tz, x, y -> height(tz, x, y) != null }
            val heights = LinkedHashMap<Pair<Int, Int>, ByteArray>()
            if (heightMax != null) for ((x, y) in PieceKey.tiles(s.x, s.y, hz)) height(hz, x, y)?.let { heights[x to y] = it }
            val cars = drive()
            val outdoors = map.keys.filterNot { (x, y) -> openMapTiles(x, y) }.toSet().takeIf { it.size < map.size }
            val key = PieceKey.of(s.x, s.y, z, { x, y -> map[x to y] }, hz, { x, y -> heights[x to y] }, outdoors != null, cars, outdoors = { x, y -> outdoors != null && x to y in outdoors })
            return SquareTiles(s, z, map.keys.toSet(), hz, heights.keys.toSet(), outdoors != null, cars, key, outdoors.orEmpty())
        }

        /** The piece of [t] as a file, its tiles read again from [source]. */
        fun build(t: SquareTiles, source: Source, decoder: ImageDecoder): PartitionedGraphBuild.Piece {
            val s = t.square
            val sampler = if (t.heights.isEmpty()) null else PartitionedGraphBuild.ownHeights(s.x, s.y, t.heightZoom, decoder) { z, x, y -> if (x to y in t.heights) source.height(z, x, y) else null }
            return PartitionedGraphBuild(sampler).partition(t.z, s.x, s.y, t.ids, PieceCut.fileName(s.x, s.y), t.key, 0L, t.openMapTiles, t.drive, t.outdoors.mapTo(HashSet()) { (x, y) -> TileIds.fromZxy(t.z, x, y) }) { z, x, y -> source.mapTile(z, x, y) }
        }
    }
}

/**
 * T578a: the copy picked for a block (ADR 0089 item 5), read through the phone's one door ([HeldTiles]): each tile from the first
 * copy in the pick's order that has it, a map's tile cut at its box last; never one kept from browsing, never the world overview,
 * and an empty tile is as none, so no wider tile stands in for it.
 *
 * [mapsOver] names the open maps over a block and [drives] says whether a map's archive knows the roads for cars.
 * [kept] may answer a block's [stamp] from before while nothing the phone holds changed, and [hash] a
 * tile's, told the [generation] read before any tile of the block was.
 * With [only] and [zoom], the map tiles of one copy alone at one zoom: what a graph built before there were pieces was built from.
 * T573b: the map tiles that only the holders named by [without] hold in a block count for nothing: areas that have it not whole.
 */
class PickedTiles(
    private val held: HeldTiles, private val pick: (BlockKey) -> HeldBlock, private val mapsOver: (Square) -> List<String> = { emptyList() },
    private val drives: (copy: String) -> Boolean = { true }, private val only: (HeldTile) -> Boolean = { true }, private val zoom: Int? = null,
    private val kept: (Square, () -> String?) -> String? = { _, work -> work() }, private val generation: () -> Long = { 0 },
    private val hash: (at: Long, HeldTile) -> ByteArray? = { _, t -> t.hash() }, private val without: (Square) -> Set<String> = { emptySet() },
) : SquareTiles.Source {
    private fun tile(role: Holdings.Role, z: Int, x: Int, y: Int): HeldTile? = held.filled(role, z, x, y, NOT_KEPT) { role == Holdings.Role.DEM || only(it) && counts(it) }

    private fun counts(t: HeldTile): Boolean = (t.z - PartitionedGraphBuild.ZOOM).let { up -> up < 0 || t.holders.isEmpty() || !without(Square(t.x shr up, t.y shr up)).containsAll(t.holders) }

    private fun mapBlock(s: Square): HeldBlock = io.github.jasondorjeshort.dystopo.app.search.WholeBlocks.without(pick(BlockKey(BlockLayer.MAP, PartitionedGraphBuild.ZOOM, s.x, s.y)), without(s))

    /** The same door, the map tiles of the copies [only] takes, at [zoom]. */
    fun of(zoom: Int, only: (HeldTile) -> Boolean) = PickedTiles(held, pick, mapsOver, drives, only, zoom, kept, generation, hash, without)
    override fun mapTile(z: Int, x: Int, y: Int): ByteArray? = tile(Holdings.Role.VECTOR, z, x, y)?.bytes
    override fun height(z: Int, x: Int, y: Int): ByteArray? = tile(Holdings.Role.DEM, z, x, y)?.bytes

    /** Null too for a [zoom] above the blocks': no block has a key there ([PieceKey.of]). */
    override fun tiles(s: Square): SquareTiles? {
        if (zoom != null && zoom < PartitionedGraphBuild.ZOOM) return null
        val at = generation()
        val b = mapBlock(s)
        val z = zoom ?: zoomOf(s, b) ?: return null
        val read = HashMap<Pair<Int, Int>, Pair<String, MapSchema?>>()
        val high = HashMap<Triple<Int, Int, Int>, String>()
        val tops = PieceKey.MAX_HEIGHT_ZOOM downTo LEAST_HEIGHT_ZOOM
        val top = tops.firstOrNull { hz -> PieceKey.tiles(s.x, s.y, hz).any { (x, y) -> tile(Holdings.Role.DEM, hz, x, y) != null } }
        return SquareTiles.of(
            s, z, { x, y -> tile(Holdings.Role.VECTOR, z, x, y)?.let { t -> read[x to y] = t.copy to t.schema; hash(at, t) } },
            top, { hz, x, y -> tile(Holdings.Role.DEM, hz, x, y)?.let { t -> high[Triple(hz, x, y)] = t.copy; hash(at, t) } },
            openMapTiles = { x, y -> read.getValue(x to y).let { (copy, schema) -> openMapTiles(copy, schema) } },
            drive = { read.values.map { it.first }.toSet().all { !it.startsWith(HeldTiles.MAP_COPY) || drives(it) } },
        )?.also { t -> t.copies = t.map.mapTo(HashSet()) { read.getValue(it).first }.also { all -> t.heights.mapTo(all) { (x, y) -> high.getValue(Triple(t.heightZoom, x, y)) } } }
    }

    /**
     * What decides the block's key, told without reading a tile: the copies held here and the tiles each has ([HeldBlock.id]), the
     * maps over it, and the versions the key and the build have. Equal stamps, equal tiles; null when nothing is held here.
     */
    fun stamp(s: Square): String? = kept(s) { stampNow(s) }

    /** T578b: whether some map or area has a map tile in the block that a piece can be built from: only then does any piece of it answer. Reads no tile: an empty one counts. */
    fun holds(s: Square): Boolean = heldZoom(s, mapBlock(s)) != null

    /** Whether a copy has the map tile, by what it says it holds; [tile] reads it. */
    private fun there(z: Int, x: Int, y: Int): Boolean = held.at(Holdings.Role.VECTOR, z, x, y).any { it.how !in NOT_KEPT && only(it) && counts(it) }

    /** [zoomOf] without reading a tile: for each block of a long route's ends, up to 1,500 of them. */
    private fun heldZoom(s: Square, b: HeldBlock): Int? = mapZoom(b) { tz -> PieceKey.tiles(s.x, s.y, tz).any { (x, y) -> there(tz, x, y) } }

    private fun zoomOf(s: Square, b: HeldBlock): Int? = mapZoom(b) { tz -> PieceKey.tiles(s.x, s.y, tz).any { (x, y) -> tile(Holdings.Role.VECTOR, tz, x, y) != null } }

    /** T578b: the ground of the block that is held, as z14 tiles: where the detailed roads end and the major ones go on. Reads no tile. */
    fun ground(s: Square): List<Long> {
        val b = mapBlock(s)
        val z = heldZoom(s, b) ?: return emptyList()
        val up = RoutingGraphBuilder.MAX_ZOOM - z
        return PieceKey.tiles(s.x, s.y, z).filter { (x, y) -> b.parts.any { it.tiles.has(BlockTiles.index(b.key, z, x, y)) } || there(z, x, y) }
            .flatMap { (x, y) -> (0 until (1 shl 2 * up)).map { i -> TileIds.fromZxy(RoutingGraphBuilder.MAX_ZOOM, (x shl up) + i % (1 shl up), (y shl up) + i / (1 shl up)) } }
    }

    private fun stampNow(s: Square): String? {
        val b = mapBlock(s)
        val maps = mapsOver(s)
        if (b.pick == null && maps.isEmpty()) return null
        val heights = (PieceKey.MAX_HEIGHT_ZOOM downTo LEAST_HEIGHT_ZOOM).flatMap { z -> PieceKey.tiles(s.x, s.y, z).map { (x, y) -> pick(BlockKey(BlockLayer.ELEVATION, z, x, y)).id } }
        return AreaGraphFiles.hash("$RULES|${b.id}|${maps.sorted().joinToString(",")}|${heights.joinToString("|")}")
    }

    companion object {
        private val NOT_KEPT = setOf(HeldTile.How.BROWSED, HeldTile.How.OVERVIEW)

        /** The shallowest heights a piece is given: under them a road's climb says nothing. */
        const val LEAST_HEIGHT_ZOOM = 10

        /** Every version a stamp stands for, with this class's own rules (the first number: raise it when they change). */
        private val RULES = "2|${GraphTileFile.VERSION}|${PieceKey.PREFIX}|${TileHash.VERSION}"

        /** A map's tile is read as its archive says, as the server reads it; any other as the public schema unless it is marked otherwise. */
        fun openMapTiles(copy: String, schema: MapSchema?): Boolean = if (copy.startsWith(HeldTiles.MAP_COPY)) schema == MapSchema.PUBLIC else schema != MapSchema.OUTDOORS

        /**
         * Pure (`RoutePiecesTest`): the zoom block [b]'s roads are read at: z14, or the deepest that gives the whole of the ground
         * held. A shallower one is taken only where a copy holds ground there that no tile at the deeper zoom covers, and that copy
         * has nothing at the deeper zoom in this block; where it has, the tile that lacks is one its source has none of. So one
         * deep tile beside a wide shallower copy does not leave the rest of the block without roads. [cut]: a map cut at its box has
         * a tile at this zoom. Null when nothing is held at z11 to z14.
         */
        fun mapZoom(b: HeldBlock, cut: (z: Int) -> Boolean): Int? {
            fun HeldPart.at(z: Int, x: Int, y: Int) = tiles.has(BlockTiles.index(b.key, z, x, y))
            fun HeldPart.reaches(z: Int) = PieceKey.tiles(b.key.x, b.key.y, z).any { (x, y) -> at(z, x, y) }
            var deepest: Int? = null
            for (z in SquareTiles.ZOOMS) {
                if (b.parts.none { it.reaches(z) } && !cut(z)) continue
                if (deepest == null) deepest = z
                if (z == PartitionedGraphBuild.ZOOM) return z
                val less = PieceKey.tiles(b.key.x, b.key.y, z - 1).any { (x, y) ->
                    val over = b.parts.filter { it.at(z - 1, x, y) }
                    over.isNotEmpty() && over.none { it.reaches(z) } && (0..3).any { i -> b.parts.none { it.at(z, 2 * x + i % 2, 2 * y + i / 2) } }
                }
                if (!less) return z
            }
            return deepest
        }
    }
}

/**
 * T578a: a graph file from before there were pieces, one for a whole area or pack, current for its tiles: [piece] cuts a block's
 * piece out of it. Read by range, opened and closed for each, so it may be deleted at any time.
 */
class OldGraph(val file: File, val archive: GraphTileArchive, val own: SquareTiles.Source) {
    private val cuts = HashMap<Square, PieceFile>()

    /** Names this file, as the stamp its pieces' keys are remembered under. */
    val stamp: String = AreaGraphFiles.hash("old|${archive.source.fingerprint}|${archive.source.demFingerprint}|${file.length()}")

    /** The blocks it has a piece for. */
    val blocks: Set<Square> = archive.entries.map { Square(it.x, it.y) }.toSet()

    fun has(s: Square): Boolean = s in blocks

    fun cut(s: Square, key: String): ByteArray = PieceCut.cut(archive, s.x, s.y, key)

    /**
     * Whether [s]'s piece from this file stands for [t]: not when elevation is held there and the file has none (it was built before
     * the elevation came), or its climbs would stay unknown. One that has heights where none are held now is kept: built again it
     * would lose them. Nor where its tile cannot be read (damaged, or the file went meanwhile): the block is built then.
     */
    fun standsFor(s: Square, t: SquareTiles): Boolean = has(s) && runCatching { PieceCut.hasHeights(archive, s.x, s.y) || t.heights.isEmpty() }.getOrDefault(false)

    /** [s]'s piece answering routes from the old file until it is adopted; what is cut is kept only while memory allows. */
    fun piece(s: Square): PieceFile = synchronized(cuts) {
        cuts.getOrPut(s) {
            var kept: SoftReference<ByteArray>? = null
            PieceFile(s.x, s.y) { offset, n ->
                val b = kept?.get() ?: runCatching { cut(s, PieceKey.PREFIX + "old-" + stamp) }.getOrDefault(ByteArray(0)).also { kept = SoftReference(it) }
                b.copyOfRange(offset.coerceAtMost(b.size.toLong()).toInt(), minOf(b.size.toLong(), offset + n).toInt())
            }
        }
    }

    companion object {
        /** [file] opened when it is a graph file pieces can be cut from and [current] says it stands for the tiles held; else null. */
        fun open(file: File, own: SquareTiles.Source, current: (GraphTileArchive) -> Boolean): OldGraph? =
            runCatching { PieceCut.open { o, n -> readRange(file, o, n) } }.getOrNull()?.takeIf(current)?.let { OldGraph(file, it, own) }
    }
}

/**
 * T583a (ADR 0089 item 11): asks the server that gave a block's tiles for the block's piece, ready made (`docs/SERVER.md` › Ready
 * routing pieces), before the phone builds it. Whatever goes wrong, the answer is [Answer.No] and the phone builds the piece.
 *
 * Only [server], the one set now, is asked, and only for a block whose every tile is of its copy, so it learns nothing but the
 * block, whose tiles it gave. No ask holds up a build: at most [MOST] are under way at a server, and one more is answered No.
 * What a server's answer says of the next asks is kept by its [Server.key] while the app runs: another server starts afresh.
 *
 * [tick] waits for a reply at most so long: between two ticks the caller's look may throw, and the request is given up at once.
 */
class PieceAsks(
    private val get: PieceGet, private val clock: () -> Long, private val server: () -> Server?,
    private val tick: (CompletableFuture<HttpReply>, Long) -> Unit = { r, ms -> try { r.get(ms, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) {} catch (_: ExecutionException) {} },
) {
    /**
     * A server by its source [key], which its tiles' copies begin with, its address, and what its `/version` said last. [down]: the
     * tile fetcher could not reach it last (the home server on a walk); its probe finds out when it is there again.
     */
    class Server(val key: String, val url: String, val versions: String, val down: Boolean = false)

    sealed interface Answer {
        /** The whole piece. */
        class Ready(val bytes: ByteArray) : Answer

        /** It is being built, and may be there in [ms]. */
        class Later(val ms: Long) : Answer
        object No : Answer
    }

    /**
     * How long one asker bears with a server. An area's build ([AREA]) has other blocks to go on with. A [route] waits once, for the
     * whole of it: what it lost on answers without a piece, on silence and on a piece being built is together at most [SILENCE_MS],
     * over all its blocks and rounds. After that it asks no more. A piece that comes costs it nothing: it comes within what is left
     * of that time, sooner than it would be built ([RouteBlocks.PIECE_MS]). So a route waits at most as long as for the builds of all
     * its pieces and [SILENCE_MS] more. One thread at a time.
     */
    class Patience private constructor(val route: Boolean) {
        @Volatile private var left = SILENCE_MS
        @Volatile private var held = false
        internal val over: Boolean get() = route && left < LEAST_MS
        internal val silenceMs: Long get() = if (route) left else SILENCE_MS
        internal val totalMs: Long get() = if (route) left else TOTAL_MS
        internal fun lost(ms: Long) { if (route) left = (left - ms).coerceAtLeast(0) }

        /** Whether it waits [ms] for a piece being built: a route once, and not for one that takes longer than [HOLD_MS]. */
        internal fun holds(ms: Long): Boolean {
            if (!route || held || ms > HOLD_MS || ms > left) return false
            held = true
            lost(ms)
            return true
        }

        companion object {
            val AREA = Patience(route = false)
            fun route() = Patience(route = true)
        }
    }

    /** What one server's answers said. */
    private class Gate {
        val slots = Semaphore(MOST)
        private var until = 0L
        private var pauseMs = 0L
        private var why: String? = null
        private var without: String? = null // it has no pieces at all, by the versions it had then
        private var at: String? = null // the versions [refused] were asked under
        private val refused = LinkedHashSet<String>()
        private val counts = java.util.TreeMap<String, Long>()

        @Synchronized fun open(versions: String, key: String, now: Long): Boolean {
            if (at != versions) { refused.clear(); at = versions }
            return now >= until && without != versions && key !in refused
        }

        @Synchronized fun count(word: String) { counts[word] = (counts[word] ?: 0) + 1 }
        @Synchronized fun answered() { pauseMs = 0 }

        @Synchronized fun refuse(versions: String, key: String) {
            if (at != versions) return
            refused += key
            if (refused.size > MOST_REFUSED) refused -= refused.first()
        }

        @Synchronized fun without(versions: String, why: String) { without = versions; this.why = why }
        @Synchronized fun shut(now: Long, why: String) { until = now + HOUR_MS; this.why = why }

        /** No answer: a minute without asks, twice as long after each further one, at most an hour. */
        @Synchronized fun silent(now: Long, why: String) {
            if (now < until) return // the other ask under way met the same
            pauseMs = (pauseMs * 2).coerceIn(PAUSE_MS, HOUR_MS)
            until = now + pauseMs
            this.why = why
        }

        @Synchronized fun json(versions: String, now: Long): Map<String, Any?> = linkedMapOf(
            "asks" to counts.toMap(), "inFlight" to MOST - slots.availablePermits(), "pausedMs" to (until - now).coerceAtLeast(0),
            "without" to (without == versions), "why" to why.takeIf { now < until || without == versions },
        )
    }

    private val gates = ConcurrentHashMap<String, Gate>()

    /** Asks for [s]'s piece, its tiles [t], for an asker with [patience]. [look] is called while it waits and may throw: the asker was stopped. */
    fun ask(s: Square, t: SquareTiles, patience: Patience, look: () -> Unit): Answer {
        val from = server()?.takeUnless { it.down } ?: return Answer.No
        if (t.copies.isEmpty() || t.copies.any { it.startsWith(HeldTiles.MAP_COPY) || it.substringBefore('/') != from.key }) return Answer.No
        val gate = gates.getOrPut(from.key) { Gate() }
        if (patience.over || !gate.open(from.versions, t.key, clock())) return Answer.No
        if (!gate.slots.tryAcquire()) { gate.count("full"); return Answer.No }
        val call = try {
            get.ask("${from.url.trimEnd('/')}/route/piece?x=${s.x}&y=${s.y}&key=${t.key}", patience.silenceMs)
        } catch (e: Exception) {
            gate.slots.release()
            gate.count("silent")
            gate.silent(clock(), "${e.javaClass.simpleName}")
            return Answer.No
        }
        call.reply.whenComplete { _, _ -> gate.slots.release() } // also of one given up: until then it is under way
        val silence = patience.silenceMs
        var waited = 0L // without the time [look] kept it, while the screen was off
        var came = false
        try {
            while (!call.reply.isDone && waited < patience.totalMs) {
                val t0 = clock()
                tick(call.reply, LOOK_MS)
                waited += clock() - t0
                look()
            }
            came = call.reply.isDone
        } finally {
            if (!came) call.close()
        }
        val reply = try { if (came) call.reply.get() else null } catch (e: ExecutionException) { failed(gate, e.cause, patience, silence, waited, call.heard()); patience.lost(waited); return Answer.No }
        if (reply == null) {
            failed(gate, null, patience, silence, waited, call.heard())
            patience.lost(waited)
            return Answer.No
        }
        return judged(from, gate, s, t, reply).also { if (it !is Answer.Ready) patience.lost(waited) }
    }

    /**
     * No answer came. A route that had little patience left, or that a piece was still on its way to when it was over, has learnt
     * nothing about the server: another asker finds out.
     */
    private fun failed(gate: Gate, e: Throwable?, patience: Patience, silence: Long, waited: Long, heard: Boolean) {
        gate.count("silent")
        val short = patience.route && (e == null || e is java.net.SocketTimeoutException || e.cause is java.net.SocketTimeoutException)
        if (short && e !is ConnectFailed && (heard || silence < SILENCE_MS)) return
        if (short && e is ConnectFailed && silence < UrlConnectionPieceGet.CONNECT_MS) return
        gate.silent(clock(), e?.let { it.javaClass.simpleName } ?: "no answer in $waited ms")
    }

    private fun judged(from: Server, gate: Gate, s: Square, t: SquareTiles, reply: HttpReply): Answer {
        val said = if (reply.status == 200) null else runCatching { MiniJson.parseObject(reply.body.decodeToString()) }.getOrNull()
        val state = said?.get("state") as? String
        val why = said?.get("why") as? String
        when {
            reply.status == 200 -> {
                val fault = PieceStore.fault(s, t.key, reply.body)
                if (fault == null) { gate.count("ready"); gate.answered(); return Answer.Ready(reply.body) }
                gate.count("bad")
                gate.shut(clock(), "not the piece asked for: $fault")
            }
            reply.status == 202 && state == "building" || reply.status == 429 && state == "busy" -> {
                gate.count("$state")
                gate.answered()
                val after = reply.headers[UrlConnectionPieceGet.RETRY_AFTER]?.trim()?.toLongOrNull() ?: (said?.get("retryAfterS") as? Number)?.toLong()
                if (after != null && after in 0 until SOON_S) return Answer.Later(after.coerceAtLeast(1) * 1_000)
            }
            reply.status == 404 && said?.containsKey("state") != true -> { gate.count("older"); gate.without(from.versions, "a server without pieces") }
            reply.status == 404 && state == "none" && why == "off" -> { gate.count("off"); gate.without(from.versions, "its pieces are off") }
            reply.status == 404 && (state == "failed" || state == "none" && (why == "key" || why == "outside")) -> {
                gate.count(if (state == "failed") "failed" else "$why")
                gate.answered()
                gate.refuse(from.versions, t.key)
            }
            else -> { gate.count("other"); gate.shut(clock(), "HTTP ${reply.status}" + (state?.let { ", state ${it.take(40)}" } ?: "")) }
        }
        return Answer.No
    }

    /** `GET /route/status` `pieces.server`: what the server set now answered so far; null without one. Names neither it nor a block. */
    fun json(): Map<String, Any?>? = server()?.let { from -> mapOf("down" to from.down) + gates.getOrPut(from.key) { Gate() }.json(from.versions, clock()) }

    companion object {
        /** Asks under way at one server at most. */
        const val MOST = 2

        /** How often an area's build asks for one block before it builds it. */
        const val TIMES = 3
        const val SILENCE_MS = 5_000L
        const val TOTAL_MS = 15_000L

        /** The longest a route waits for a piece being built. */
        const val HOLD_MS = 3_000L
        const val PAUSE_MS = 60_000L
        const val HOUR_MS = 3_600_000L
        private const val LEAST_MS = 250L
        private const val LOOK_MS = 50L
        private const val SOON_S = 10L
        private const val MOST_REFUSED = 4_096

        /** Pure: the source at [url] as a server to ask; null for the public sources the phone reads itself and for a peer phone. */
        fun server(url: String, key: String, versions: Map<String, String>): Server? =
            if (url.startsWith("http://") || url.startsWith("https://")) Server(key, url, versions.toSortedMap().toString()) else null

        /** [source], the first of the fetcher's, as a server to ask. */
        fun server(source: io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher.Source): Server? =
            server(source.url, source.key, source.versions)?.let { Server(it.key, it.url, it.versions, down = source.reachable == false) }
    }
}

/**
 * T578a: brings the pieces of one area's or map's blocks up to date: those current by their stamp cost nothing; the graph its
 * holder has from before is cut into pieces ([adopt]); then each block's tiles are read and hashed, and only a block no piece has
 * the key of is built. Each piece is on the disk before the next is begun, so a stop at any moment loses at most the one in work.
 * The old graph's file stays, and answers, until every block is current ([retire]). A block another holder's old graph has with the
 * very tiles picked is cut from that one ([olds]), whichever of the two is brought up to date first.
 * [work] is told and may throw at any piece.
 * [now] is asked anew for each block: switching, installing or removing any map opens them all again and closes the files read so far.
 * A block whose tiles went that way ([moved], what the files are open as, is another then) is read again from the maps as they are
 * then. Whether a tile changed under a build is told by the key alone: a piece is kept when the tiles picked at its end have it.
 * T578b: [waits] leaves a block for later that only an automatic refresh changed ([PieceStore.waits]); [had] holds each block's last
 * fault over the runs, so that the pause after one that fails each time grows ([Fault.pauseMs]).
 * T583a: a block that would be built is first asked for of the server its tiles are from ([asks]; null: none).
 */
class PieceRun(
    private val store: PieceStore, private val now: () -> PickedTiles, private val decoder: () -> ImageDecoder, private val work: Work,
    private val moved: (Square) -> Any? = { null }, private val olds: (Square) -> List<OldGraph> = { emptyList() }, private val clock: () -> Long = { 0 },
    private val waits: (Square, String) -> Boolean = { _, _ -> false }, private val had: MutableMap<Square, Fault> = HashMap(),
    private val asks: PieceAsks? = null,
) {
    interface Work {
        /** At each tile read of a build: waits for the screen or a notified job, throws when the build is cancelled. */
        fun checkpoint()

        /** Before each piece taken over or built. */
        fun begin(s: Square) = checkpoint()

        /** Before a build: asks for the memory of [size], or throws. */
        fun admit(s: Square, size: Sizes)

        /** Runs a build in the one build turn of the app. */
        fun turn(block: () -> Unit) = block()
        fun built(s: Square, piece: PartitionedGraphBuild.Piece?, ms: Long) {}
        fun adopted(s: Square, ms: Long) {}

        /** T583a: [s]'s piece came from the server, [ms] after it was asked for. */
        fun fetched(s: Square, ms: Long) {}

        /** T583a: how long it bears with a server. */
        val patience: PieceAsks.Patience get() = PieceAsks.Patience.AREA

        /** T583a: waits [ms] for a piece the server is building; ends at once when the build is cancelled. */
        fun hold(ms: Long) {
            var left = ms
            while (left > 0) { checkpoint(); minOf(left, 50L).let { Thread.sleep(it); left -= it } }
            checkpoint()
        }

        /** [s]'s tiles are read once more: [why] they could not be, the maps having been opened anew meanwhile. */
        fun again(s: Square, why: IOException) {}
    }

    /** [read] again when it failed and [s]'s maps were opened anew meanwhile; any other failure is thrown. */
    private fun <T> steady(s: Square, read: () -> T): T {
        repeat(TRIES) {
            val was = moved(s)
            try { return read() } catch (e: IOException) { if (moved(s) == was) throw e; work.again(s, e) }
        }
        return read()
    }

    /** The piece of [s] that is current by its stamp, or null: then its tiles are to be read ([lacks]). */
    fun current(s: Square): PieceStore.Piece? = now().stamp(s)?.let { store.current(s, it) }

    /** The block whose tiles are being read or built from, under its stamp: a failure then is that block's ([tried]); null while a piece is written. */
    private var at: Pair<Square, String>? = null

    /** The tiles of [s] went on changing: no fault, and asked again after a pause ([Fault.holds]). */
    class Changing(s: Square) : IOException("the tiles of $s keep changing")

    /**
     * A block that was left out: its tiles, under [stamp], could not be read or built from at [at] ([clock]), and [why]. T578b: for
     * the [times]th time in a row; [reopened]: only because the maps were opened anew under the read, which is no fault of the block.
     */
    class Fault(val stamp: String, val why: Exception, val at: Long, val times: Int = 1, val reopened: Boolean = false) {
        /** How long the block is left out: twice as long after each failure of the same tiles, at most a day. */
        val pauseMs: Long get() = when {
            reopened -> 0
            why is Changing -> RoutePieces.CHANGING_MS
            else -> minOf(PieceStore.WAIT_MS, RoutePieces.FAILED_MS shl (times - 1).coerceIn(0, 10))
        }

        /** Whether the pause after it is over at [now]: the block is tried again then, whatever its tiles. */
        fun over(now: Long): Boolean = now - at >= pauseMs

        /** Whether the block, its tiles named by [stamp] now, is left out still: the same tiles would fail alike, and a download at work in it goes on. */
        fun holds(stamp: String?, now: Long): Boolean = stamp != null && !over(now) && (why is Changing || stamp == this.stamp)
    }

    /** The blocks that failed in this run: taking one over and then building it is one failure, not two ([Fault.times]). */
    private val counted = HashSet<Square>()

    /** Runs [work] for block [s]; a failure that is its tiles' goes to [faults], any other (a full disk, a Cancel, no memory) is thrown. */
    private fun tried(s: Square, faults: MutableMap<Square, Fault>, work: () -> Unit) {
        at = null
        val was = moved(s)
        try { work() } catch (e: Exception) {
            val stamp = if (e is Changing) "" else at?.takeIf { it.first == s && (e is IOException || e is RuntimeException) }?.second ?: throw e
            val reopened = e is IOException && e !is Changing && moved(s) != was
            val last = had[s]?.takeIf { it.stamp == stamp }
            if (!reopened && last?.holds(stamp, clock()) == true) { counted += s; faults[s] = last; return } // another build was at it when it failed: the same failure
            val before = last?.times ?: 0
            val times = if (reopened) before else if (counted.add(s)) before + 1 else maxOf(1, before)
            faults[s] = Fault(stamp, e, clock(), times, reopened).also { had[s] = it }
        } finally { at = null }
    }

    /** Whether [s] is to be brought up to date: no current piece, and not known to have no map tile. */
    fun lacks(s: Square): Boolean = lacks(store, now(), s, waits)

    /**
     * Copies every block of [old] into the store, keyed by [OldGraph.own]'s tiles, each read back. Stopped midway, the next run
     * goes on after the last piece. The old file stays ([retire]).
     */
    fun adopt(old: OldGraph) = old.blocks.forEach { adopt(old, it) }

    private fun adopt(old: OldGraph, s: Square) {
        val was = store.keyAt(s, old.stamp)
        if (was != null && store.get(s, was) != null) return
        work.begin(s)
        val t0 = System.nanoTime()
        at = now().stamp(s)?.let { s to it }
        val key = was ?: steady(s) { old.own.tiles(s) }?.takeIf { old.standsFor(s, it) }?.key ?: return // no tile there any more, or to be built ([bring])
        if (store.get(s, key) == null) {
            val cut = old.cut(s, key)
            at = null
            store.put(s, key, cut)
            work.adopted(s, (System.nanoTime() - t0) / 1_000_000)
        }
        at = null
        store.know(s, old.stamp, key)
    }

    /** Deletes [old]'s file when each of its blocks was taken over and read back whole, or built since, and none of [squares] waits for a build. */
    fun retire(old: OldGraph, squares: List<Square>): Boolean {
        if (squares.any(::lacks) || old.blocks.any { store.keyAt(it, old.stamp) == null && current(it) == null && steady(it) { old.own.tiles(it) } != null }) return false
        return old.file.delete()
    }

    /**
     * Brings [squares] up to date: first each block [old] has is taken over, then those with no current piece are built, then the old
     * file goes ([retire]). [passed] is told of each block that lacked a piece as soon as it has one, a taken over one there and then.
     * A block whose tiles fail holds no other up: it is left out, the old file stays, and the answer names it. Those of [skip] are not tried.
     * T583a: nor does one whose piece the server is still building: it comes again behind the others.
     */
    fun all(old: OldGraph?, squares: List<Square>, skip: Set<Square> = emptySet(), passed: (Square) -> Unit): Map<Square, Fault> {
        val left = LinkedHashSet(squares.filter { it !in skip && lacks(it) })
        val faults = LinkedHashMap<Square, Fault>()
        counted.clear()
        for (s in old?.blocks.orEmpty()) if (s !in skip) tried(s, faults) {
            adopt(old!!, s)
            if (s in left && steady(s) { bringOnce(s, now(), build = false) } != null) { left -= s; at = null; had -= s; passed(s) } // else another copy's tiles are picked there
        }
        class Turn(val s: Square, val asked: Int = 0, val due: Long = 0)
        val turns = ArrayDeque(left.map { Turn(it) })
        while (turns.isNotEmpty()) {
            val t = turns.removeFirst()
            if (t.asked > 0) (t.due - clock()).takeIf { it > 0 }?.let(work::hold)
            faults -= t.s
            tried(t.s, faults) {
                val b = brought(t.s, defer = !work.patience.route && t.asked < PieceAsks.TIMES - 1)
                if (b.laterMs != null) { turns.add(Turn(t.s, t.asked + 1, clock() + b.laterMs)) } else { had -= t.s; passed(t.s) }
            }
        }
        for (s in faults.filterValues { it.reopened }.keys) { faults -= s; tried(s, faults) { bring(s); had -= s; passed(s) } } // T578b: at once, from the maps as they are now
        if (faults.isEmpty()) old?.let { retire(it, squares) }
        return faults
    }

    /** [s]'s current piece, built when there is none; null when no map tile is held there. */
    fun bring(s: Square): PieceStore.Piece? = brought(s, defer = false).piece

    private fun brought(s: Square, defer: Boolean): Brought {
        repeat(TRIES) {
            val before = moved(s)
            try { bringOnce(s, now(), build = true, defer)?.let { return it } } catch (e: IOException) { if (moved(s) == before) throw e; work.again(s, e) }
        }
        throw Changing(s)
    }

    /** [laterMs]: none yet, the server is building it and is to be asked again then. */
    private class Brought(val piece: PieceStore.Piece?, val laterMs: Long? = null)

    /** T583a: what the server has for [t]; with [defer] the caller comes back later for one being built, else a route waits for it once. */
    private fun asked(s: Square, t: SquareTiles, defer: Boolean): PieceAsks.Answer {
        val from = asks ?: return PieceAsks.Answer.No
        val a = from.ask(s, t, work.patience, work::checkpoint)
        if (a !is PieceAsks.Answer.Later || defer) return a
        if (!work.patience.holds(a.ms)) return PieceAsks.Answer.No
        work.hold(a.ms)
        return from.ask(s, t, work.patience, work::checkpoint).takeIf { it is PieceAsks.Answer.Ready } ?: PieceAsks.Answer.No
    }

    /** Whether the tiles picked now are still those named by [stamp] with [key] (null: none with something in it). */
    private fun still(s: Square, stamp: String, key: String?): Boolean = now().let { it.stamp(s) == stamp && it.tiles(s)?.key == key }

    /** [bring] from the tiles [picked] has; null when they changed meanwhile, or, without [build], when no piece has their key. */
    private fun bringOnce(s: Square, picked: PickedTiles, build: Boolean, defer: Boolean = false): Brought? {
        val stamp = picked.stamp(s) ?: return Brought(null)
        store.current(s, stamp)?.let { return Brought(it) }
        if (store.keyAt(s, stamp) == NONE) return Brought(null)
        if (build) work.begin(s)
        at = s to stamp
        val t = picked.tiles(s) ?: run { if (!still(s, stamp, null)) return null; at = null; store.know(s, stamp, NONE); return Brought(null) }
        var piece = store.get(s, t.key) ?: olds(s).firstOrNull { o -> o.standsFor(s, t) && o.own.tiles(s)?.key == t.key }?.let { o ->
            val t0 = System.nanoTime()
            runCatching { store.put(s, t.key, o.cut(s, t.key)) }.getOrNull()?.also { work.adopted(s, (System.nanoTime() - t0) / 1_000_000) } // its file may go meanwhile: then built
        }
        if (piece == null && !build) return null
        if (piece == null) { // T583a: before the memory and the build turn are asked for, so that it holds up no other build
            val t0 = System.nanoTime()
            when (val a = asked(s, t, defer)) {
                is PieceAsks.Answer.Later -> return Brought(null, a.ms)
                is PieceAsks.Answer.Ready -> {
                    if (!still(s, stamp, t.key)) return null
                    at = null
                    piece = store.put(s, t.key, a.bytes)
                    work.fetched(s, (System.nanoTime() - t0) / 1_000_000)
                }
                PieceAsks.Answer.No -> {}
            }
        }
        if (piece == null) {
            work.admit(s, AreaGraphFiles.measure(t.z, t.ids.sorted(), openMapTiles = t.openMapTiles) { z, x, y -> picked.mapTile(z, x, y) })
            work.turn {
                piece = store.get(s, t.key) // another build may have made it meanwhile
                if (piece == null) {
                    val t0 = System.nanoTime()
                    var lost = false // a tile the key names was not there for the build
                    val gated = object : SquareTiles.Source by picked {
                        override fun mapTile(z: Int, x: Int, y: Int): ByteArray? { work.checkpoint(); return picked.mapTile(z, x, y).also { if (it == null) lost = true } }
                        override fun height(z: Int, x: Int, y: Int): ByteArray? = picked.height(z, x, y).also { if (it == null) lost = true }
                    }
                    val p = SquareTiles.build(t, gated, decoder())
                    // Built from the very tiles the key names, or not kept: one may have gone or been stored anew meanwhile. The tiles
                    // are asked, not the picks' numbers, which are others too for a block the picks forgot ([HeldPicks.generationOf]).
                    if (!lost && still(s, stamp, t.key)) {
                        at = null
                        piece = store.put(s, t.key, p.file)
                        work.built(s, p, (System.nanoTime() - t0) / 1_000_000)
                    }
                }
            }
        }
        return piece?.takeIf { now().stamp(s) == stamp }?.let { at = null; store.know(s, stamp, t.key); store.get(s, t.key); store.trim(s); Brought(it) }
    }

    companion object {
        private const val TRIES = 5

        /** Kept as the key of a block whose copies have no map tile with something in it. */
        const val NONE = "none"

        fun lacks(store: PieceStore, picked: PickedTiles, s: Square, waits: (Square, String) -> Boolean = { _, _ -> false }): Boolean =
            picked.stamp(s).let { it != null && store.keyAt(s, it) != NONE && store.current(s, it) == null && !waits(s, it) }
    }
}

/**
 * T578a: the app's one [store] of routing pieces (`files/routing/pieces/`), over the tiles the phone holds now. [AreaRouting] and
 * [RoutePlanner] ask it for the pieces of an area's or a map's blocks and build what is missing where they always did.
 */
object RoutePieces {
    const val DIR = "routing/pieces"

    val store: PieceStore by lazy { PieceStore(File(DystopoApp.instance.filesDir, DIR)) { RoutePlanner.tileCache.forget(it) } }

    /** Pieces built and taken over from older graphs this process, and the time they took (`GET /route/status` `pieces`). */
    val built = AtomicLong()
    val adopted = AtomicLong()
    private val builtMs = AtomicLong()
    private val adoptedMs = AtomicLong()
    @Volatile private var lastBuilt: List<String> = emptyList()

    /** T583a: those a server had ready. */
    val fetched = AtomicLong()
    private val fetchedMs = AtomicLong()
    @Volatile private var lastFetched: List<String> = emptyList()

    fun picked(app: DystopoApp): PickedTiles {
        val t = app.tiles
        return PickedTiles(t.held, t.picks::block, { s -> mapsOver(t.packs, s) }, drives = { copy -> t.packs.regions.firstOrNull { it.osmId == copy }?.osm?.let { RoutingGraphBuilder.driveCapable(it.metadata) } ?: true }, generation = { t.picks.generation }, hash = { at, tile -> damaged(tile); hashes.of(t, at, tile) }, kept = { s, work ->
            val now = t.picks.generation // before the picks are asked: a change meanwhile makes the next ask work it out again
            stamps[s]?.takeIf { it.tiles === t && it.generation == now }?.let { it.stamp } ?: work().also { stamps[s] = Stamped(t, now, it) }
        }, without = io.github.jasondorjeshort.dystopo.app.search.AreaTiles.whole::missing)
    }

    /**
     * The last tiles' hashes while nothing held changed: a block two maps and an area lie over is hashed for each one's old graph and
     * for the pick, its heights the same every time, and decoding a tile is most of what a takeover costs.
     */
    private val hashes = Hashes()

    class Hashes(private val keep: Int = 4096) {
        private var under: Pair<Any, Long>? = null
        private val of = object : LinkedHashMap<String, Any>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?) = size > keep
        }

        /** [t]'s hash, kept under [tiles] and [generation], which the caller read before the tile: one stored anew meanwhile is hashed again. */
        fun of(tiles: Any, generation: Long, t: HeldTile, work: (HeldTile) -> ByteArray? = { it.hash() }): ByteArray? {
            val name = "${t.role} ${t.copy} ${t.z}/${t.x}/${t.y} ${t.how}"
            synchronized(this) {
                val now = tiles to generation
                if (under != now) { of.clear(); under = now }
                of[name]?.let { return it as? ByteArray }
            }
            val h = work(t)
            synchronized(this) { if (under == tiles to generation) of[name] = h ?: Unit }
            return h
        }
    }

    private class Stamped(val tiles: Any, val generation: Long, val stamp: String?)

    /** Each block's stamp while nothing held changed: one takes 23 picks, more than the picks' own memory holds for a large area. */
    private val stamps = ConcurrentHashMap<Square, Stamped>()

    private fun mapsOver(packs: PackSet, s: Square): List<String> {
        val t = PackPrecedence.tileBounds(PartitionedGraphBuild.ZOOM, s.x, s.y)
        fun over(b: io.github.jasondorjeshort.dystopo.packs.PackBounds) = b.minLon < t.maxLon && t.minLon < b.maxLon && b.minLat < t.maxLat && t.minLat < b.maxLat
        return packs.regions.flatMap { r -> listOfNotNull(r.osmId.takeIf { r.osmCoverage?.bounds?.let(::over) == true }, r.demId.takeIf { r.demCoverage?.bounds?.let(::over) == true }?.let { "dem $it" }) }
    }

    // ---- T578b: what waits, and what a route runs on ----

    /** Each block's last fault, whoever tried it ([PieceRun.Fault]). */
    private val faults = ConcurrentHashMap<Square, PieceRun.Fault>()

    /** T578b: what the pieces are and why some are not, for [RoutePlanner.standing]: the tiles held, the pieces, each block's last fault. */
    fun standing(app: DystopoApp): List<Any?> = listOf(seen(app), store.changes, HashMap(faults))

    /** Those of [squares] not tried now: their tiles failed a while ago ([PieceRun.Fault.holds]). */
    fun leftOut(app: DystopoApp, squares: Collection<Square>): Set<Square> = picked(app).let { p -> squares.filter { s -> faults[s]?.holds(p.stamp(s), SystemClock.elapsedRealtime()) == true }.toSet() }

    /** What automatic refreshes leave to wait ([RefreshMarks]), on a thread of its own: a large area's stamps take seconds. */
    private val marks: RefreshMarks by lazy {
        RefreshMarks(store, Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-route-marks").apply { isDaemon = true } }, { picked(DystopoApp.instance)::stamp }, AreaRouting::allBlocksOf) { Log.w(RoutePlanner.TAG, "routing pieces: the marks of a refresh", it) }
    }

    /** Whether [s], its tiles named [stamp], waits for its piece to be a day old ([PieceStore.waits]). */
    fun waits(s: Square, stamp: String): Boolean = store.waits(s, stamp, System.currentTimeMillis(), changing = marks.changing(s))

    /** A download of area [id] begins, before its first tile, or (not [auto]) its removal. */
    fun refreshing(id: String, auto: Boolean) { runCatching { marks.began(id, auto) }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: before the refresh of $id", it) } } // not noted, its changes are due

    /** T575: the blocks of area [id] on the list, for [changing] once its edit is saved, when that id is gone; none where they cannot be read. */
    fun groundOf(id: String): Set<Square> = runCatching { AreaRouting.allBlocksOf(id).toSet() }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: the ground of $id", it) }.getOrDefault(emptySet())

    /** T575: the user's edit changes tiles of [ground], before the first of them goes. */
    fun changing(ground: Set<Square>) { runCatching { marks.changed(ground) }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: before an edit's tiles go", it) } }

    /** An automatic refresh is about to fetch tile [z]/[x]/[y] of [route], or to note it as fetched. */
    fun reached(route: String, z: Int, x: Int, y: Int) {
        val layer = BlockLayer.entries.firstOrNull { it.route == route } ?: return
        for (s in RefreshMarks.under(layer, z, x, y)) marks.reached(s)
    }

    /** The area a download is at work in, when [s] is a block of it: its tiles may go on changing until it ends ([GraphBuilds.downloadId]). */
    fun loading(s: Square): String? = io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.job?.takeIf { it.running }?.id?.takeIf { s in AreaRouting.allBlocksOf(it) }

    /** T573b: the unfinished area a download is at work in, when it still brings ground on the straight way between two ends ([RouteBlocks.coming]). */
    fun coming(from: Pair<Double, Double>, to: Pair<Double, Double>): String? {
        val r = io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.job?.takeIf { it.running }?.id?.let(io.github.jasondorjeshort.dystopo.app.areas.Areas::get) ?: return null
        val tiles = io.github.jasondorjeshort.dystopo.app.search.AreaTiles
        return r.id.takeIf { tiles.isUnfinished(r) && RouteBlocks.coming(RouteBlocks.along(listOf(from, to)), tiles.whole.all(r), tiles.whole.of(r).squares).isNotEmpty() }
    }

    /** The download of area [id] ended: an automatic refresh ([auto]) leaves what it changed to wait; after any other the area is due. */
    fun refreshed(id: String, auto: Boolean) {
        runCatching { marks.ended(id, auto) }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: the marks of $id", it) }
        GraphBuilds.ended(GraphBuilds.downloadId(id), GraphBuilds.End.READY)
    }

    /** The maps were opened anew, [was] before and [now] after: what those that came, went or were replaced lie over is the user's change. */
    fun reopened(was: PackSet, now: PackSet) {
        fun boxes(p: PackSet) = p.regions.flatMap { r -> listOfNotNull(r.osmCoverage?.let { r.osmId to it.bounds }, r.demCoverage?.let { "dem ${r.demId}" to it.bounds }) }.map { (id, b) -> id to doubleArrayOf(b.minLon, b.minLat, b.maxLon, b.maxLat) }
        runCatching { marks.reopened(RefreshMarks.changed(boxes(was), boxes(now))) }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: the marks under the maps opened anew", it) }
    }

    /**
     * The pieces for one route, found as its search comes to them ([PieceFinder]); those of [checked] are looked at for changes
     * first. No holder's own look ([looker]) is waited for: it takes seconds for a large map.
     */
    fun finder(app: DystopoApp, checked: Set<Square>): PieceFinder {
        val p = picked(app)
        val t = app.tiles
        val olds by lazy { RoutePlanner.olds(app) + AreaRouting.olds(app) }
        val wide by lazy { RoutePlanner.wides(app) }
        return PieceFinder(
            store, p, checked, { s -> stamps[s]?.takeIf { it.tiles === t && it.generation == t.picks.generation }?.stamp }, ::waits,
            { s ->
                olds.filter { it.first.has(s) }.takeIf { it.isNotEmpty() }?.let { o ->
                    val b = t.picks.block(BlockKey(BlockLayer.MAP, PartitionedGraphBuild.ZOOM, s.x, s.y))
                    o.minByOrNull { PieceNet.rank(b, it.second) }!!.first.piece(s)
                }
            },
            { s -> wide.firstOrNull { s in it.files }?.files?.get(s)?.file }, ::loading, RoutePlanner.tileCache::isCorrupt, // T578d
        )
    }

    /**
     * The network over [squares] as it stands: each block's current piece; else the one cut from its holder's [old] graph; else the
     * piece used there last (T578b: whatever changed it since). None in a block no map or area has a road tile of any more. [mine]
     * tells the holder's own part of a block ([PieceNet.rank]).
     */
    fun net(app: DystopoApp, squares: List<Square>, old: OldGraph?, mine: (HeldPart) -> Boolean): PieceNet {
        val p = picked(app)
        val had = old?.archive?.entries?.map { Square(it.x, it.y) }?.toSet().orEmpty()
        val out = LinkedHashMap<Square, PieceNet.Held>()
        for (s in squares) {
            val stamp = p.stamp(s) ?: continue
            val now = store.current(s, stamp)
            if (now != null) { out[s] = PieceNet.Held(now.graph, PieceNet.CURRENT, now.length); continue }
            if (store.keyAt(s, stamp) == PieceRun.NONE || !p.holds(s)) continue
            val rank = PieceNet.rank(app.tiles.picks.block(BlockKey(BlockLayer.MAP, PartitionedGraphBuild.ZOOM, s.x, s.y)), mine)
            if (s in had) out[s] = PieceNet.Held(old!!.piece(s), rank, 0)
            else store.last(s)?.let { out[s] = PieceNet.Held(it.graph, rank, it.length) }
        }
        return PieceNet(out)
    }

    /** Pure: the blocks the tiles [ids] of zoom [z] (z11 or deeper) lie in, in their order. */
    fun squares(z: Int, ids: Sequence<Long>): List<Square> {
        val up = z - PartitionedGraphBuild.ZOOM
        return ids.map { id -> TileIds.toZxy(id).let { Square(it.x shr up, it.y shr up) } }.distinct().toList()
    }

    /** A build the heap guard refused at [square]; [never]: it can never fit this phone's heap. */
    class Refused(val admission: HeapGuard.Admission, val square: Square, val estimateBytes: Long, val never: Boolean) : Exception("routes for $square were refused by the heap guard")

    /** Asks the heap guard for the memory of block [s]'s build of [size] for [title]: only when the heap free now is under it, or a test's limit is set. */
    fun admit(title: String, s: Square, size: Sizes, force: Boolean): HeapGuard.Admission? {
        val est = size.densestEstimateBytes
        val limit = RoutePlanner.guardMaxBytes
        if (force || limit == null && est <= HeapGuard.Heap.now().spareBytes) return null
        val never = limit == null && AreaRouting.cannotFit(est, Runtime.getRuntime().maxMemory())
        val a = HeapGuard.admitBuild("routes $title $s", est, false, limit, if (never) 0L else HeapGuard.BUILD_WAIT_MS)
        if (a.refused) throw Refused(a, s, est, never)
        return a
    }

    /** What the pieces were looked up under: another value, and an open network is looked up again before the next route. */
    data class Seen(val tiles: Any, val generation: Long, val damaged: Long)

    fun seen(app: DystopoApp): Seen = app.tiles.let { t -> Seen(t, t.picks.generation, RoutePlanner.tileCache.loadErrors) }

    /** The tiles of one copy alone ([only]) at [zoom], from the maps as they are open at each call: an old graph outlives a reopening of them. */
    fun own(app: DystopoApp, zoom: Int, only: (HeldTile) -> Boolean): SquareTiles.Source = Now { picked(app).of(zoom, only) }

    class Now(private val source: () -> SquareTiles.Source) : SquareTiles.Source {
        override fun tiles(s: Square) = source().tiles(s)
        override fun mapTile(z: Int, x: Int, y: Int) = source().mapTile(z, x, y)
        override fun height(z: Int, x: Int, y: Int) = source().height(z, x, y)
    }

    /**
     * What a holder's failed build leaves for its next one: how many real failures there were in a row, the [blocks] left out, [words],
     * when it was ([at]), and whether it [stopped] there and then: the fault was no block's.
     */
    class Failure(val count: Int, val blocks: Map<Square, PieceRun.Fault>, val words: String, val at: Long, val stopped: Boolean) {
        /** Whether a use at [now] tries it again though nothing changed: a read may fail once. */
        fun due(now: Long): Boolean = if (stopped) count <= RETRIES && now - at >= FAILED_MS else blocks.values.any { it.over(now) }
    }

    /** How long a block that failed is left out the first time ([PieceRun.Fault.pauseMs]), or a build that stopped is not begun again, while the tiles are the same; and one whose tiles kept changing. */
    const val FAILED_MS = 600_000L
    const val CHANGING_MS = 60_000L

    /** Every other block of a holder's [of] is up to date; [left] are out, those of [fresh] since this build. */
    class Broken(val left: Map<Square, PieceRun.Fault>, val fresh: Set<Square>, of: Int) : Exception(
        left.entries.first().let { (s, f) -> "${left.size} of $of blocks left out, $s first: ${f.why.javaClass.simpleName}: ${f.why.message}" },
    )

    /**
     * Pure (`RoutePiecesTest`): the failures in a row, [before] until now, after a build that began under [was] failed with [e]. One
     * counts only when the tiles or the phone are at fault: not when a block went on changing, when the maps were opened anew under a
     * read, or when the blocks left out were not tried.
     */
    fun failures(before: Int, e: Exception, was: Seen?, now: Seen): Int {
        fun real(e: Exception) = !(e is PieceRun.Changing || e is IOException && was?.tiles != now.tiles)
        return if (if (e is Broken) e.fresh.any { real(e.left.getValue(it).why) } else real(e)) before + 1 else before
    }

    /** The [Failure] after [e] at [at], [before] being the one before it. */
    fun failed(before: Failure?, e: Exception, was: Seen?, now: Seen, at: Long = SystemClock.elapsedRealtime()): Failure {
        val n = failures(before?.count ?: 0, e, was, now)
        return if (e is Broken) Failure(n, e.left, e.message!!, at, stopped = false) else Failure(n, before?.blocks.orEmpty(), "${e.javaClass.simpleName}: ${e.message}", at, stopped = true)
    }

    /** Before a holder of [squares] is built, again when it failed ([f]; null: it did not): the blocks left out still ([skips]). */
    fun leftOut(app: DystopoApp, title: String, squares: Collection<Square>, f: Failure?): Map<Square, PieceRun.Fault> {
        val p = picked(app)
        return skips(squares, f?.blocks.orEmpty(), faults, p::stamp, SystemClock.elapsedRealtime()).also {
            if (f != null || it.isNotEmpty()) Log.i(RoutePlanner.TAG, "routes for $title: looked at${if (f == null) "" else " again (failed ${f.count} times: ${f.words})"}, ${it.size} blocks left out still")
        }
    }

    /**
     * Pure: what a holder of [squares] does not try at [now]: the blocks its [own] last build left out, and those any other build did
     * ([shared]), a route's too. Not one that only kept changing under another: the download at work there may be this holder's, over now.
     */
    fun skips(squares: Collection<Square>, own: Map<Square, PieceRun.Fault>, shared: Map<Square, PieceRun.Fault>, stamp: (Square) -> String?, now: Long): Map<Square, PieceRun.Fault> =
        (own + squares.mapNotNull { s -> shared[s]?.takeIf { it.why !is PieceRun.Changing }?.let { s to it } }).filter { (s, f) -> f.holds(stamp(s), now) }

    /**
     * Pure: whether the maps' list may be taken as whole for the [sweep]: the app's folder on the shared storage ([external], null when
     * the system has none now) is [mounted]. A map on a storage that is away is missing from the list without an error.
     */
    fun sweeps(external: File?, mounted: (File) -> Boolean): Boolean = external != null && mounted(external)

    /** How often a holder whose build failed is built again when what the phone holds changes. */
    const val RETRIES = 3

    /**
     * Whether a holder whose look was under [seen] is looked at again at [at]: what the phone holds changed since, and it is open, or its
     * build failed no more than [RETRIES] times in a row ([failures]): a map with a damaged file is not built at every change; or a
     * pause after the failure [f] is over ([Failure.due]). The look costs no retry, and the build after it leaves out the blocks that
     * would fail alike ([leftOut]).
     */
    fun again(status: String?, seen: Seen?, now: Seen, f: Failure?, at: Long = SystemClock.elapsedRealtime()): Boolean = when (status) {
        "ready" -> seen != now
        "error" -> seen != null && seen != now && (f?.count ?: 0) <= RETRIES || f?.due(at) == true
        else -> false
    }

    fun noteAgain(title: String, s: Square, why: IOException) {
        Log.i(RoutePlanner.TAG, "routes for $title: block $s read again, the maps were opened anew (${why.javaClass.simpleName})")
    }

    fun run(app: DystopoApp, work: PieceRun.Work, waits: (Square, String) -> Boolean = ::waits): PieceRun {
        recheck()
        return PieceRun(store, { picked(app) }, { TileService.demDecoder() }, work, { app.tiles }, { AreaRouting.oldGraphs(app, it) + RoutePlanner.oldGraphs(app, it) }, SystemClock::elapsedRealtime, waits, faults, asks)
    }

    /** T583a: the asks of the server the user set. */
    private val asks = PieceAsks(UrlConnectionPieceGet(), SystemClock::elapsedRealtime, { io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(DystopoApp.instance).pieceServer() })

    /**
     * Looks a new state's pieces up, apart from the two workers that take over and build: what an area or a map has answers at once,
     * also while another's build goes on for an hour.
     */
    val looker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-route-pieces").apply { isDaemon = true } }

    /** How long a route waits for the look at a holder whose tiles changed before it goes on with what the look before found. */
    const val LOOK_MS = 1_500L

    /** What [looker] found of a holder: its blocks, its graph from before there were pieces, those no piece is current for, and [ms]. */
    class Looked(val zoom: Int, val squares: List<Square>, val old: OldGraph?, val lacking: List<Square>, val ms: Long)

    fun lacking(app: DystopoApp, squares: List<Square>): List<Square> = picked(app).let { p -> squares.filter { PieceRun.lacks(store, p, it, ::waits) } }

    /** [f]'s result, its failure thrown as it was. */
    fun <T> of(f: Future<T>): T = try { f.get() } catch (e: ExecutionException) { throw e.cause ?: e }

    /** The graph files from before there were pieces, opened, by path, under what they were opened as. */
    private val olds = ConcurrentHashMap<String, Pair<String, OldGraph?>>()

    /** [file] as an [OldGraph] through [open], once while the file and its holder's [stamp] are the same; null when it is none, or gone. */
    fun old(file: File, stamp: String, open: () -> OldGraph?): OldGraph? {
        if (!file.isFile) { olds.remove(file.path); return null }
        val now = "$stamp ${file.length()} ${file.lastModified()}"
        olds[file.path]?.let { (was, g) -> if (was == now) return g }
        return open().also { olds[file.path] = now to it }
    }

    /** The pieces a route found damaged are read again and go when they are, so their blocks are owed. */
    private fun recheck() {
        for (c in RoutePlanner.tileCache.corrupt()) {
            val m = PIECE.matchEntire(c["file"].toString()) ?: continue
            val s = Square(m.groupValues[1].toInt(), m.groupValues[2].toInt())
            for (key in store.keys(s)) store.distrust(s, key)
        }
    }

    private val PIECE = Regex("""^piece-(\d+)-(\d+)$""")

    fun noteBuilt(s: Square, ms: Long) { built.incrementAndGet(); builtMs.addAndGet(ms); synchronized(this) { lastBuilt = (lastBuilt + "$s").takeLast(12) } }
    fun noteFetched(s: Square, ms: Long) { fetched.incrementAndGet(); fetchedMs.addAndGet(ms); synchronized(this) { lastFetched = (lastFetched + "$s").takeLast(12) } }
    fun noteAdopted(ms: Long) { adopted.incrementAndGet(); adoptedMs.addAndGet(ms) }

    /** The holes routes met: a piece whose file went, was replaced or is damaged, named by its block, with why. */
    fun holes(): List<String> = RoutePlanner.tileCache.corrupt().mapNotNull { c -> PIECE.matchEntire(c["file"].toString())?.let { "${Square(it.groupValues[1].toInt(), it.groupValues[2].toInt())}: ${c["error"]}" } }

    /**
     * Deletes the pieces of blocks nothing on the phone lies over any more: no area, whatever its state, and no offline map, in use,
     * switched off or not opened, by their boxes, and that hold no map tile: an area's tiles reach past its box, and a block with only
     * those is built and routed on as any other. Pieces took hours to build, so any doubt keeps them all: an area whose manifest is
     * there and whose record is not ([missing]: the records were not read whole), a map with an archive that does not read, a storage
     * that is away ([sweeps]). T578c: an area that ends above the blocks' zoom keeps none ([mayRoute]): a country's roads row lies over
     * every block of the country.
     */
    fun sweep(app: DystopoApp) {
        runCatching {
            val boxes = boxes(app, ::mayRoute) ?: return
            for (s in orphans(store.squares(), boxes, picked(app)::holds)) store.remove(s)
        }.onFailure { Log.w(RoutePlanner.TAG, "routing pieces: the sweep", it) }
    }

    /** The boxes (west, south, east, north) of every area and offline map on the phone, in use or not; null on any doubt that these are all ([sweep]). [which]: the areas that count. */
    fun boxes(app: DystopoApp, which: (Areas.Record) -> Boolean = { true }): List<DoubleArray>? {
        if (!sweeps(app.getExternalFilesDir(null)) { Environment.getExternalStorageState(it) in MOUNTED }) return null
        val areas = Areas.all()
        val manifests = File(app.filesDir, Areas.DIR).list() ?: if (areas.isEmpty()) emptyArray() else return null
        if (missing(manifests.toList(), areas.map { it.id }.toSet())) return null
        val maps = io.github.jasondorjeshort.dystopo.app.packs.PackManager.get(app).list()
        if (maps.any { it.errors.isNotEmpty() || it.info.bounds == null }) return null
        return (areas.filter(which).map { it.area.bounds } + maps.map { it.info.bounds!! } + // T587: a pack that is an area by its note, but not yet on the list
            io.github.jasondorjeshort.dystopo.app.packs.MapFiles.files.all().filter { it.pack != null }.map { it.box }).map { doubleArrayOf(it.minLon, it.minLat, it.maxLon, it.maxLat) }
    }

    /**
     * T578c, pure (`RoutePiecesTest`): whether a piece may be built of [r]'s tiles, by the zooms its record names, so that no tile is looked
     * for: down to the blocks' zoom or deeper, now or once a download or a raise of detail that runs, waits or was cut short is done. A
     * record this build cannot read counts: nothing is known of what it holds.
     */
    fun mayRoute(r: Areas.Record): Boolean = r.opaque != null || maxOf(r.area.maxZoom, r.heldArea.maxZoom) >= PartitionedGraphBuild.ZOOM

    /** Pure: whether [files], the areas' folder, has the manifest (`<id>.json`) of an area that is not one of [records]. */
    fun missing(files: List<String>, records: Set<String>): Boolean = files.any { f -> MANIFEST.matchEntire(f)?.let { it.groupValues[1] !in records } == true }

    private val MOUNTED = setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)

    private val MANIFEST = Regex("^(a[0-9a-f]{4,16})\\.json$")

    /** Pure: those of [squares] no box of [boxes] (west, south, east, north) touches and nothing in use [holds] ground in. */
    fun orphans(squares: Set<Square>, boxes: List<DoubleArray>, holds: (Square) -> Boolean = { false }): List<Square> = squares.filter { s ->
        val t = PackPrecedence.tileBounds(PartitionedGraphBuild.ZOOM, s.x, s.y)
        boxes.none { it[0] <= t.maxLon && t.minLon <= it[2] && it[1] <= t.maxLat && t.minLat <= it[3] } && !holds(s)
    }

    // ---- debug: a block's piece as a test wants it (`POST /areas/fixture/pieces`, T578b) ----

    /** What [fixture] does to a block. */
    val FIXTURES = listOf("changed", "refreshed", "due", "hole", "fail", "mend")

    /** The blocks whose tiles a test has fail (`fail`), as a damaged file would. */
    private val failing: MutableSet<Square> = ConcurrentHashMap.newKeySet()

    private fun damaged(t: HeldTile) {
        val up = t.z - PartitionedGraphBuild.ZOOM
        if (failing.isNotEmpty() && up >= 0 && Square(t.x shr up, t.y shr up) in failing) throw IOException("a test's damaged tile")
    }

    /**
     * `changed`: [s]'s piece becomes that of other tiles than are held, as after an update the user asked for; `refreshed`: the same, as
     * after an automatic refresh; `due`: what waits there waits no longer; `hole`: no piece;
     * `fail`: no piece, and its tiles cannot be read until `mend`, which forgets that they failed too. False when there was nothing to do it to.
     */
    fun fixture(app: DystopoApp, s: Square, act: String): Boolean {
        when (act) {
            "due" -> { store.release(listOf(s)); return true }
            "hole" -> return store.remove(s)
            "fail" -> { failing += s; return store.remove(s) }
            "mend" -> { failing -= s; faults.remove(s); return true }
        }
        val a = store.last(s)?.graph?.archive ?: return false
        val key = PieceKey.PREFIX + String.format(java.util.Locale.US, "%032x", System.nanoTime())
        val bytes = PieceCut.cut(a, s.x, s.y, key)
        store.remove(s)
        store.put(s, key, bytes)
        if (act == "refreshed") picked(app).stamp(s)?.let { store.hold(s, it) }
        return true
    }

    // ---- debug: a graph as the last release left it (`POST /areas/fixture/old-graph`) ----

    /** The mark's format line of the last release before the pieces (v0.1.60). */
    const val OLD_FORMAT = "dysg8-z11"

    /** Pure: [g] as a graph file of version 8: this version's, whose layout is the same, under 8 and with the header's checksum made to fit. */
    fun oldFile(g: io.github.jasondorjeshort.dystopo.routing.RoutingGraph): ByteArray = GraphTileFile.encode(g).also { b ->
        val end = 9 + (0..3).sumOf { (b[5 + it].toInt() and 0xFF) shl (8 * it) } - 4
        b[4] = 8
        var h = 0x811C9DC5.toInt() // FNV-1a, as [GraphTileFile] writes it
        for (i in 0 until end) h = (h xor (b[i].toInt() and 0xFF)) * 0x01000193
        for (i in 0..3) b[end + i] = (h ushr (8 * i)).toByte()
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "dir" to store.dir.path, "blocks" to store.squares().size, "files" to store.count(), "bytes" to store.bytes(),
        "built" to built.get(), "builtMs" to builtMs.get(), "lastBuilt" to lastBuilt, "adopted" to adopted.get(), "adoptedMs" to adoptedMs.get(), "holes" to holes(),
        "fetched" to fetched.get(), "fetchedMs" to fetchedMs.get(), "lastFetched" to lastFetched, "server" to asks.json(), // T583a
        "ask" to RouteAsk.json(), "leftOut" to faults.entries.take(12).map { (s, f) -> linkedMapOf("block" to "$s", "why" to "${f.why.javaClass.simpleName}: ${f.why.message}", "times" to f.times, "pauseMs" to f.pauseMs, "leftMs" to (f.at + f.pauseMs - SystemClock.elapsedRealtime()).coerceAtLeast(0)) }, // T578b
    )
}

/**
 * The pieces a network (an area's or a map's) answers with, by block. [rank] says which of two holders' answers for one block a
 * route takes: a current piece first, then the old graph of the copy that is the block's pick, then any other old graph.
 * [wide]: the old graph of a map that ends above the blocks' zoom ([RoutePlanner.SHALLOW]): it answers where nothing else does.
 */
class PieceNet(val files: Map<Square, Held>, val wide: Boolean = false) {
    class Held(val file: PieceFile, val rank: Int, val bytes: Long = 0)

    fun has(lat: Double, lon: Double): Boolean = Square(
        io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(lon, PartitionedGraphBuild.ZOOM).toInt(), io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(lat, PartitionedGraphBuild.ZOOM).toInt(),
    ) in files

    val bytes: Long get() = files.values.sumOf { it.bytes }

    /** Opens every piece's header. */
    val nodes: Int get() = files.values.sumOf { it.file.archive?.nodeCount ?: 0 }
    val edges: Int get() = files.values.sumOf { it.file.archive?.edgeCount ?: 0 }

    /** Without the blocks of [other]. */
    fun outside(other: (Square) -> Boolean): PieceNet = PieceNet(files.filterKeys { !other(it) }, wide)

    companion object {
        const val CURRENT = 0
        private const val LAST = Int.MAX_VALUE

        /** The network of [old] alone, after every other holder's in each block. */
        fun wide(old: OldGraph) = PieceNet(old.blocks.associateWith { Held(old.piece(it), LAST) }, wide = true)

        /**
         * The rank of a piece of block [b] made from one holder's copy alone, the part [of] says is its own: after a current piece, in
         * the block's own order of copies. So of two maps under an area the finer one answers in every block, not now one and now the
         * other, whose roads do not meet at a block's border.
         */
        fun rank(b: HeldBlock, of: (HeldPart) -> Boolean): Int = 1 + b.parts.indexOfFirst(of).let { if (it < 0) b.parts.size else it }

        /** One piece a block over all of [nets]: two networks of the same ground never run beside each other. */
        fun merge(nets: List<PieceNet>): List<PieceFile> {
            val best = LinkedHashMap<Square, Held>()
            for (n in nets) for ((s, h) in n.files) if (best[s].let { it == null || h.rank < it.rank }) best[s] = h
            return best.values.map { it.file }
        }
    }
}
