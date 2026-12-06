package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerFormat
import io.github.jasondorjeshort.dystopo.areas.CellLedgerSink
import io.github.jasondorjeshort.dystopo.areas.CellLedgerSource
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * T443b (ADR 0060 as amended 2026-12-03, build step 3): the cell ledger on the phone, `no_backup/tiles.cells` beside the tile
 * index (`tiles.index`; a file inside the tree would trip the snapshot's validator, `TileIndex.validate`). It holds only cell
 * facts (version, fetched-at, failures; T443's [CellRecord]); what is present stays the index's ([TileCache]). Written with
 * T443's codec ([CellLedgerFormat]): an append-only journal of framed records.
 *
 * - **One writer.** [append] updates the live records in memory at once (so the next [records] sees it) and queues the frame for
 *   the writer thread (`tile-cells`), which writes every frame in order: a `write(2)` whenever its queue runs dry (a cell's end is
 *   a record, so the file is flushed at cell boundaries, and at most every [FLUSH_MS] under a steady stream), a sync every
 *   [SYNC_MS] or [SYNC_RECORDS] records, never per tile. [flush] waits for the queue to reach the disk's page cache (the area
 *   download calls it before it saves its cursor, so a kill never leaves a cursor ahead of the ledger).
 * - **A torn tail.** At the load the file is read whole as a stream ([CellLedgerFormat.read]); a torn tail is cut at the last
 *   whole record (the file truncated to `validBytes`) before anything is appended.
 * - **Compaction.** When the file passes twice its live records' bytes plus [COMPACT_SLACK], the writer writes the live records
 *   into `tiles.cells.tmp`, syncs it and renames it over the ledger (records are facts that replace whole, so a frame queued
 *   meanwhile and written again after it is harmless).
 * - **Which index it follows** (the rule, `docs/reference/android-online.md` › The cell ledger): the header file
 *   `tiles.cells.head` holds two snapshot generations of the index (`TileCache.generation`), `follows` and `pending`. Before each
 *   write of the index's snapshot ([TileCache.SnapshotHook.before]) a header that follows the index's generation now is written as
 *   (that generation, the next); once the snapshot is in place ([TileCache.SnapshotHook.after]) as (the next, the next). The
 *   ledger follows the index when the index's generation at the load is one of the two. So a kill at any point between the two
 *   writes keeps the ledger (the index loads at one of the two generations), and a store another build wrote a snapshot of (a
 *   v0.1.54 build ignores `tiles.cells`, and writes its snapshot at its stop) does not follow: its generation has moved past both.
 *   A build that ran without writing a snapshot changed nothing the index keeps.
 * - **No follow, no ledger, another format.** Until T443j the ledger is rebuilt only for a small store ([smallStoreKeys] keys in
 *   the index, [SMALL_STORE_KEYS]): one pass over the index's keys, a record per cell and version that holds a tile (fetched-at
 *   the rebuild's time, never 0); its presence is still judged against the index tile by tile (`CellProgress`). A larger store is
 *   left [STATE_BUILDING]: nothing is appended, a download resumes from its cursor and coverage reads the index's rows.
 * - **Clear** of every tile ([TileCache.clearHooks]) empties it; a tile removed from the index ([TileCache.onIndex]) whose cell has
 *   a record at its version made whole appends `removed` for it (the cell is no longer whole there).
 *
 * `GET /areas/cells` `ledger`, `GET /debug/cache` `ledger` ([json]).
 */
class CellLedger(
    /** The ledger's file (`<store>.cells` beside `<store>.index`). */
    val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The largest index (keys) rebuilt here when the ledger does not follow it ([SMALL_STORE_KEYS]; tests lower it). */
    internal val smallStoreKeys: Int = SMALL_STORE_KEYS,
    /** Compaction's slack ([COMPACT_SLACK]; tests lower it). */
    private val compactSlack: Long = COMPACT_SLACK,
) : TileCache.SnapshotHook {
    val headFile = File(file.parentFile, file.name + ".head")
    private val headTmp = File(file.parentFile, file.name + ".head.tmp")
    val tmpFile = File(file.parentFile, file.name + ".tmp")

    /** [STATE_LOADING] until [load] ends, then [STATE_READY], [STATE_BUILDING] or [STATE_FAILED]. */
    @Volatile var state: String = STATE_LOADING
        private set

    val ready: Boolean get() = state == STATE_READY

    private val lock = Any()
    // Under [lock]: the live records by key (one per version held), and their bytes in the journal.
    private val byKey = HashMap<CellKey, Array<CellRecord>>()
    private var liveRecords = 0L
    private var liveBytes = 0L
    private val loaded = CountDownLatch(1)

    // The writer's state (its thread alone, but [fileBytes] read anywhere).
    @Volatile var fileBytes = 0L
        private set
    private val queue = LinkedBlockingQueue<Op>()
    @Volatile private var writer: Thread? = null

    val appends = AtomicLong()
    val droppedAppends = AtomicLong()
    val flushes = AtomicLong()
    val syncs = AtomicLong()
    val compactions = AtomicLong()
    val removedByIndex = AtomicLong()
    @Volatile var lastLoad: Map<String, Any?>? = null
        private set
    @Volatile var lastRebuild: Map<String, Any?>? = null
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var stateWhy: String? = null
        private set
    private val headLock = Any()

    private sealed class Op {
        class Append(val frame: ByteArray) : Op()
        class Flush(val done: CountDownLatch, val sync: Boolean) : Op()
        object Compact : Op()
        class Rewrite(val done: CountDownLatch?) : Op()
    }

    // --- reading ---

    /** The live records of [key], one per version held (none while the ledger is not [ready]). */
    fun records(key: CellKey): List<CellRecord> = synchronized(lock) { byKey[key]?.toList().orEmpty() }

    /** The ledger as `CellProgress` reads it. */
    fun view(): CellLedgerView = if (!ready) CellLedgerView.EMPTY else CellLedgerView { records(it) }

    /** Cells held (with at least one live record) and live records. */
    val cells: Int get() = synchronized(lock) { byKey.size }

    /** Waits up to [ms] for [load] to end; true when it has. */
    fun awaitLoaded(ms: Long): Boolean = loaded.await(ms, TimeUnit.MILLISECONDS)

    // --- writing ---

    /** Appends [r] (see the class comment); dropped (counted) while the ledger is not [ready]. */
    fun append(r: CellRecord) {
        if (!ready) { droppedAppends.incrementAndGet(); return }
        val frame = CellLedgerFormat.frame(r)
        synchronized(lock) { applyLocked(r, frame.size) }
        appends.incrementAndGet()
        queue.add(Op.Append(frame))
    }

    /** Waits (up to [waitMs]) for every record appended so far to be written ([sync]: and synced). False on a timeout. */
    fun flush(waitMs: Long = 2_000, sync: Boolean = false): Boolean {
        if (writer == null) return true
        val done = CountDownLatch(1)
        queue.add(Op.Flush(done, sync))
        return done.await(waitMs, TimeUnit.MILLISECONDS)
    }

    /** Under [lock]: [r] over the live records, as [CellLedgerFormat]'s resolution has it. */
    private fun applyLocked(r: CellRecord, bytes: Int) {
        val cur = byKey[r.key]
        val i = cur?.indexOfFirst { it.version == r.version } ?: -1
        if (i >= 0) {
            liveBytes -= CellLedgerFormat.recordBytes(cur!![i])
            liveRecords--
        }
        if (r.removed) {
            if (cur != null && i >= 0) {
                if (cur.size == 1) byKey.remove(r.key) else byKey[r.key] = cur.filterIndexed { k, _ -> k != i }.toTypedArray()
            }
            return
        }
        byKey[r.key] = when {
            cur == null -> arrayOf(r)
            i >= 0 -> cur.copyOf().also { it[i] = r }
            else -> cur + r
        }
        liveBytes += bytes
        liveRecords++
    }

    // --- the index's hooks ---

    /** T443b: [TileCache.onIndex]: a tile removed from the index takes its cell's record at its version off, when there is one. */
    fun indexChanged(key: String, present: Boolean) {
        if (present || !ready) return
        val k = cellOf(key) ?: return
        val rec = synchronized(lock) { byKey[k.first]?.firstOrNull { it.version == k.second && it.fetchedAtMs > 0 } } ?: return
        removedByIndex.incrementAndGet()
        append(CellRecord(rec.key, rec.version, rec.fetchedAtMs, rec.failures, removed = true))
    }

    /** T443b: [TileCache.clearHooks]: every tile went, so every cell fact goes; the ledger stays ready and follows. */
    fun cleared(generation: Long) {
        synchronized(lock) {
            byKey.clear()
            liveBytes = 0
            liveRecords = 0
        }
        if (ready) {
            val done = CountDownLatch(1)
            queue.add(Op.Rewrite(done))
            done.await(5, TimeUnit.SECONDS)
            synchronized(headLock) { writeHead(generation, generation) }
        }
    }

    override fun before(generation: Long, next: Long) = synchronized(headLock) {
        val h = readHead() ?: return
        if (generation == h.first || generation == h.second) writeHead(generation, next)
    }

    override fun after(generation: Long) = synchronized(headLock) {
        val h = readHead() ?: return
        if (h.second == generation) writeHead(generation, generation)
    }

    // --- the load ---

    /**
     * Reads the ledger once the index is whole (on a thread of its own; [TileCache.whenReady]): the live records, a torn tail cut;
     * then the rule ([follows]): following, it is [STATE_READY]; not, rebuilt when the index is small, else [STATE_BUILDING].
     * [generation] and [keys] are the index's (its snapshot's generation now, its entries), [forEachKey] walks its keys.
     */
    fun load(generation: () -> Long, keys: Int, forEachKey: ((String) -> Unit) -> Unit) {
        val t0 = System.nanoTime()
        try {
            val read = readFile()
            val gen = generation()
            val head = synchronized(headLock) { readHead() }
            val follows = follows(head, gen, read.status)
            lastLoad = linkedMapOf(
                "status" to read.status.name.lowercase(), "records" to read.records, "validBytes" to read.validBytes, "droppedBytes" to read.droppedBytes,
                "head" to head?.let { listOf(it.first, it.second) }, "generation" to gen, "follows" to follows, "ms" to (System.nanoTime() - t0) / 1_000_000,
            )
            when {
                follows -> {
                    if (read.status == CellLedgerFormat.Status.TORN_TAIL) RandomAccessFile(file, "rw").use { it.setLength(read.validBytes) } // T443's follow-up
                    fileBytes = file.length()
                    state = STATE_READY
                    stateWhy = null
                    startWriter()
                    if (compactDue()) queue.add(Op.Compact)
                }
                keys <= smallStoreKeys -> rebuild(gen, keys, forEachKey, why(head, gen, read.status))
                else -> {
                    synchronized(lock) { byKey.clear(); liveBytes = 0; liveRecords = 0 }
                    stateWhy = "${why(head, gen, read.status)}; the index holds $keys keys, over the $smallStoreKeys rebuilt here (T443j builds it)"
                    state = STATE_BUILDING
                }
            }
            log("cell ledger: $state ${stateWhy ?: ""} $lastLoad")
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            state = STATE_FAILED
            log("cell ledger: the load failed", t)
        } finally {
            loaded.countDown()
        }
    }

    /** The live records of the file read into memory (a file not usable leaves none). */
    private fun readFile(): CellLedgerFormat.ReadResult {
        synchronized(lock) { byKey.clear(); liveBytes = 0; liveRecords = 0 }
        if (!file.isFile) return CellLedgerFormat.ReadResult(CellLedgerFormat.Status.EMPTY, 0, 0, 0, null)
        return BufferedInputStream(FileInputStream(file), 1 shl 16).use { input ->
            val r = CellLedgerFormat.read(CellLedgerSource { b, o, n -> input.read(b, o, n) }) { rec ->
                synchronized(lock) { applyLocked(rec, CellLedgerFormat.recordBytes(rec)) }
            }
            if (!r.usable) synchronized(lock) { byKey.clear(); liveBytes = 0; liveRecords = 0 }
            r
        }
    }

    private fun why(head: Pair<Long, Long>?, gen: Long, status: CellLedgerFormat.Status): String = when {
        status == CellLedgerFormat.Status.NOT_A_LEDGER || status == CellLedgerFormat.Status.VERSION_MISMATCH -> "the file is ${status.name.lowercase()}"
        head == null && !file.isFile -> "no ledger"
        head == null -> "no header"
        else -> "the index is at generation $gen, the ledger follows ${head.first} (pending ${head.second})"
    }

    /** Rebuilds the ledger from the index's keys: a record per cell and version holding a tile, fetched-at now. */
    private fun rebuild(gen: Long, keys: Int, forEachKey: ((String) -> Unit) -> Unit, why: String) {
        val t0 = System.nanoTime()
        val now = clock()
        val seen = HashSet<Pair<CellKey, String>>()
        var tiles = 0L
        forEachKey { k -> cellOf(k)?.let { seen.add(it); tiles++ } }
        synchronized(lock) {
            byKey.clear(); liveBytes = 0; liveRecords = 0
            for ((key, version) in seen) {
                val r = CellRecord(key, version, now)
                applyLocked(r, CellLedgerFormat.recordBytes(r))
            }
        }
        writeWhole()
        synchronized(headLock) { writeHead(gen, gen) }
        state = STATE_READY
        stateWhy = null
        lastRebuild = linkedMapOf("why" to why, "keys" to keys, "tiles" to tiles, "cells" to seen.size, "at" to now, "ms" to (System.nanoTime() - t0) / 1_000_000)
        startWriter()
    }

    // --- the writer ---

    private fun startWriter() {
        synchronized(this) {
            if (writer != null) return
            writer = Thread(::writeLoop, "tile-cells").apply { isDaemon = true; start() }
        }
    }

    private fun writeLoop() {
        var out: FileOutputStream? = null
        var buf: BufferedOutputStream? = null
        var dirty = false
        var unsynced = 0
        var lastSync = clock()
        var lastFlush = clock()
        fun open() {
            if (out != null) return
            file.parentFile?.mkdirs()
            if (!file.isFile || file.length() < CellLedgerFormat.HEADER_BYTES) FileOutputStream(file).use { it.write(CellLedgerFormat.header()) }
            out = FileOutputStream(file, true)
            buf = BufferedOutputStream(out, 1 shl 15)
            fileBytes = file.length()
        }
        fun close() {
            runCatching { buf?.flush() }
            runCatching { out?.close() }
            out = null
            buf = null
        }
        fun flushNow(sync: Boolean) {
            if (buf == null) return
            buf!!.flush()
            flushes.incrementAndGet()
            lastFlush = clock()
            if (sync || unsynced >= SYNC_RECORDS || clock() - lastSync >= SYNC_MS) {
                out!!.fd.sync()
                syncs.incrementAndGet()
                unsynced = 0
                lastSync = clock()
                dirty = false
            }
        }
        while (true) {
            try {
                val op = queue.poll(if (dirty) SYNC_MS else 60_000, TimeUnit.MILLISECONDS)
                when (op) {
                    null -> if (dirty) flushNow(sync = true)
                    is Op.Append -> {
                        open()
                        buf!!.write(op.frame)
                        fileBytes += op.frame.size
                        dirty = true
                        unsynced++
                        if (queue.isEmpty() || clock() - lastFlush >= FLUSH_MS) flushNow(sync = false)
                        if (queue.isEmpty() && compactDue()) queue.add(Op.Compact)
                    }
                    is Op.Flush -> {
                        if (buf != null) flushNow(op.sync)
                        op.done.countDown()
                        if (queue.isEmpty() && compactDue()) queue.add(Op.Compact)
                    }
                    Op.Compact -> {
                        if (!compactDue()) continue
                        close()
                        writeWhole()
                        compactions.incrementAndGet()
                        dirty = false
                        unsynced = 0
                    }
                    is Op.Rewrite -> {
                        close()
                        writeWhole()
                        dirty = false
                        op.done?.countDown()
                    }
                }
            } catch (_: InterruptedException) {
                close()
                return
            } catch (t: Throwable) {
                lastError = "${t.javaClass.simpleName}: ${t.message}"
                log("cell ledger: a write failed", t)
                close()
            }
        }
    }

    private fun compactDue(): Boolean = synchronized(lock) { fileBytes > 2 * (liveBytes + CellLedgerFormat.HEADER_BYTES) + compactSlack }

    /** The live records written into [tmpFile], synced and renamed over [file] (compaction, a rebuild, Clear). */
    private fun writeWhole() {
        val records = synchronized(lock) { byKey.values.flatMap { it.asList() } }
        file.parentFile?.mkdirs()
        FileOutputStream(tmpFile).use { fos ->
            val out = BufferedOutputStream(fos, 1 shl 16)
            val sink = CellLedgerSink { b, o, n -> out.write(b, o, n) }
            CellLedgerFormat.writeHeader(sink)
            for (r in records) CellLedgerFormat.append(sink, r)
            out.flush()
            fos.fd.sync()
        }
        Files.move(tmpFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        fileBytes = file.length()
    }

    /** Stops the writer (what it has queued is written first); the ledger reads on and appends nothing more. Tests, and a store let go. */
    fun close() {
        flush(sync = true)
        state = STATE_CLOSED
        writer?.interrupt()
        writer?.join(2_000)
        writer = null
    }

    /** Android's log; nothing on the JVM's tests (no `android.util.Log` there). */
    private fun log(msg: String, t: Throwable? = null) {
        runCatching { if (t == null) Log.i(TAG, msg) else Log.w(TAG, msg, t) }
    }

    // --- the header ---

    /** The header's two generations (`follows`, `pending`), or null when there is none or it does not read. */
    internal fun readHead(): Pair<Long, Long>? = runCatching {
        val p = headFile.readText().trim().split(' ')
        if (p.size != 4 || p[0] != HEAD_MAGIC || p[1] != "1") null else p[2].toLong() to p[3].toLong()
    }.getOrNull()

    private fun writeHead(follows: Long, pending: Long) {
        runCatching {
            headFile.parentFile?.mkdirs()
            FileOutputStream(headTmp).use { it.write("$HEAD_MAGIC 1 $follows $pending\n".toByteArray()); it.fd.sync() }
            Files.move(headTmp.toPath(), headFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { lastError = "the header: ${it.message}" }
    }

    /** `GET /areas/cells` and `GET /debug/cache` `ledger`. */
    fun json(): Map<String, Any?> {
        val (cells, records, bytes) = synchronized(lock) { Triple(byKey.size, liveRecords, liveBytes) }
        return linkedMapOf(
            "state" to state, "why" to stateWhy, "file" to file.name, "fileBytes" to fileBytes, "liveBytes" to bytes, "cells" to cells, "records" to records,
            "heapBytes" to cells * HEAP_PER_CELL, "head" to readHead()?.let { mapOf("follows" to it.first, "pending" to it.second) },
            "appends" to appends.get(), "droppedAppends" to droppedAppends.get(), "flushes" to flushes.get(), "syncs" to syncs.get(),
            "compactions" to compactions.get(), "removedByIndex" to removedByIndex.get(), "load" to lastLoad, "rebuild" to lastRebuild,
            "smallStoreKeys" to smallStoreKeys, "error" to lastError,
        )
    }

    companion object {
        const val STATE_LOADING = "loading"
        const val STATE_READY = "ready"
        const val STATE_BUILDING = "building"
        const val STATE_FAILED = "failed"
        const val STATE_CLOSED = "closed"

        /**
         * Until T443j: the largest index (entries) whose ledger is rebuilt at the load when it does not follow. One pass over the
         * keys under the cache's lock in chunks: about 200,000 keys took under 2 s on the emulator, and a downloaded area of
         * Rainier's park at full detail is about 12,000 tiles.
         */
        const val SMALL_STORE_KEYS = 200_000

        /** The writer's `write(2)` at most this long after a record under a steady stream (else when its queue runs dry). */
        const val FLUSH_MS = 2_000L

        /** A sync at most this long after an unsynced record, or after [SYNC_RECORDS] records. */
        const val SYNC_MS = 5_000L
        const val SYNC_RECORDS = 64

        /** Compaction once the file passes twice its live bytes by this much. */
        const val COMPACT_SLACK = 256L * 1024

        /** A live cell's heap, about (its key, a record, the map's entry): `heapBytes` is an estimate. */
        const val HEAP_PER_CELL = 200L

        private const val HEAD_MAGIC = "DYCH"
        private const val TAG = "DystopoCells"

        /** The routes the ledger keeps (an area download's). */
        val ROUTES = setOf("dem", "osm")

        /**
         * The rule ([CellLedger]'s comment): the ledger follows the index when its header names the index's generation as
         * `follows` or `pending` and the file is usable (a file of another format does not follow). Pure, tested.
         */
        fun follows(head: Pair<Long, Long>?, generation: Long, status: CellLedgerFormat.Status): Boolean =
            head != null && (generation == head.first || generation == head.second) &&
                status != CellLedgerFormat.Status.NOT_A_LEDGER && status != CellLedgerFormat.Status.VERSION_MISMATCH

        /** The cell and version of tile key `<source>/<route>[@<version>]/<z>/<x>/<y>.<ext>` of a route kept here ([ROUTES]); null for any other. */
        fun cellOf(key: String): Pair<CellKey, String>? {
            val s1 = key.indexOf('/')
            if (s1 <= 0) return null
            val s2 = key.indexOf('/', s1 + 1)
            if (s2 < 0) return null
            val rv = key.substring(s1 + 1, s2)
            val at = rv.indexOf('@')
            val route = if (at < 0) rv else rv.substring(0, at)
            if (route !in ROUTES) return null
            val t = io.github.jasondorjeshort.dystopo.areas.AreaPins.tileOf(key) ?: return null
            if (key.count { it == '/' } != 4) return null
            return Cells.keyOf(key.substring(0, s1), route, t.first, t.second, t.third) to (if (at < 0) "" else rv.substring(at + 1))
        }
    }
}
