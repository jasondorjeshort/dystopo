package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerFormat
import io.github.jasondorjeshort.dystopo.areas.CellLedgerSink
import io.github.jasondorjeshort.dystopo.areas.CellLedgerSource
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.CellSchemas
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
 * - **No follow, no ledger, another format: the build** (T443j, ADR 0071). The ledger is built from the index by one pass over
 *   its keys ([build]), whatever the store's size (T443b's inline rebuild of a small store is folded in: one path), on the load's
 *   thread and through no other writer: until it ends the ledger is [STATE_BUILDING], [append] drops, the writer thread is not
 *   started, so the build is the file's one writer. A record per cell and version holding a tile, fetched-at its area record's
 *   last download time ([Dater]; the build's time where no area holds it, never 0). It works only where the index walk may
 *   ([gate], ADR 0071 §1: on screen or under a notified job), pauses between chunks and batches when the gate shuts (§3), and
 *   journals its position in the cell order (`tiles.cells.build`) after each batch of [BUILD_BATCH] cells is synced, so a kill
 *   resumes after the last batch written (§4). Meanwhile downloads walk rows from their cursor and coverage reads the index's rows.
 * - **Clear** of every tile ([TileCache.clearHooks]) empties it (a build under way starts over); a tile removed from the index
 *   ([TileCache.onIndex]) whose cell has a record at its version made whole appends `removed` for it (the cell is no longer whole
 *   there); a tile added while a build runs is given a record at the build's end, if its cell has none.
 * - **The tiles' schemas** (T564, ADR 0089 item 2; [SchemaMarks]): a map tile's mark lies in its cell's record
 *   ([CellRecord.schemas]). [mark] puts it into the live record at once and the record into the file with the cell's next one, at a
 *   [flush], or [SYNC_MS] later, so never once per tile. A record appended without marks ([append]) keeps those the cell has. A cell
 *   never made whole has a record with fetched-at 0 for its marks alone, which every reader of the ledger passes over. A tile
 *   removed takes its mark with it. A ledger built from the index has none: its tiles read as unknown, which costs them rank
 *   against another copy and never a fetch. The phone's own readers' tiles are public by their source and never marked.
 *
 * `GET /areas/cells` `ledger`, `GET /debug/cache` `ledger` ([json]).
 */
class CellLedger(
    /** The ledger's file (`<store>.cells` beside `<store>.index`). */
    val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Compaction's slack ([COMPACT_SLACK]; tests lower it). */
    private val compactSlack: Long = COMPACT_SLACK,
    /** T443j: whether the build may work now (ADR 0071: the index walk's gate; [WalkGate.OPEN] on the JVM). */
    private val gate: WalkGate = WalkGate.forPlatform(),
    /** T443j: the area records' last download times, asked once per build run ([areasDater] on the phone). */
    private val dater: () -> Dater = { Dater.NONE },
    /** T443j: cells written between two syncs and journal writes ([BUILD_BATCH]; tests lower it). */
    private val batchCells: Int = BUILD_BATCH,
    /** T443j (debug builds): a sleep after each chunk of the scan and each batch written, so a pause or a kill can be tried midway. */
    private val pace: () -> Pace = { Pace.NONE },
) : TileCache.SnapshotHook, SchemaMarks {
    val headFile = File(file.parentFile, file.name + ".head")
    private val headTmp = File(file.parentFile, file.name + ".head.tmp")
    val tmpFile = File(file.parentFile, file.name + ".tmp")
    /** T443j: the build's journal (its position in the cell order), present only while a build is under way. */
    val buildFile = File(file.parentFile, file.name + ".build")
    private val buildTmp = File(file.parentFile, file.name + ".build.tmp")

    /** [STATE_LOADING] until [load] reads the file, then [STATE_READY], [STATE_BUILDING] (until the build ends) or [STATE_FAILED]. */
    @Volatile var state: String = STATE_LOADING
        private set

    val ready: Boolean get() = state == STATE_READY

    private val lock = Any()
    // Under [lock]: the live records by key (one per version held), and their bytes in the journal.
    private val byKey = HashMap<CellKey, Array<CellRecord>>()
    private var liveRecords = 0L
    private var liveBytes = 0L
    /** T564: under [lock]: the live records whose marks are not queued for the file yet. */
    private val unwritten = LinkedHashSet<Pair<CellKey, String>>()
    /** T564: when [unwritten] got its first entry ([System.nanoTime]); 0 while it is empty. Written under [lock]. */
    @Volatile private var unwrittenSinceNs = 0L
    /** T564: marks made while the ledger is not [ready], put in at its load's or build's end; [LATE_KEYS_MAX] at most. */
    private val early = ConcurrentLinkedQueue<Pair<String, MapSchema>>()
    private val earlyCount = AtomicInteger()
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
    /** T443j: this process's build ([Build]), null when the ledger followed the index (`rebuild` in [json], T443b's name). */
    @Volatile var lastRebuild: Build? = null
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var stateWhy: String? = null
        private set
    private val headLock = Any()
    /** T443j: under [headLock]: the snapshot write in flight ([before] seen, [after] not yet), so the build's end writes a header that follows it. */
    private var inFlight: Pair<Long, Long>? = null
    /** T443j: Clears since the process started (a build under way starts over when it moves). */
    private val clearEpoch = AtomicInteger()
    /** T443j: tiles added to the index while a build runs ([indexChanged]), given a record at its end. */
    private val lateKeys = ConcurrentLinkedQueue<String>()
    private val lateCount = AtomicInteger()
    @Volatile private var stopping = false
    @Volatile private var buildThread: Thread? = null

    /** T443j (tests): called after each batch's journal write with the batches written this run (a test throws to stop it as a kill). */
    @Volatile internal var afterBatch: ((Int) -> Unit)? = null

    private sealed class Op {
        class Append(val frame: ByteArray) : Op()
        class Flush(val done: CountDownLatch, val sync: Boolean) : Op()
        object Compact : Op()
        /** T564: marks are waiting ([unwritten]): the writer looks again within [SYNC_MS]. */
        object Marks : Op()
        class Rewrite(val done: CountDownLatch?) : Op()
    }

    // --- reading ---

    /** The live records of [key], one per version held (none while the ledger is not [ready]). */
    fun records(key: CellKey): List<CellRecord> = synchronized(lock) { byKey[key]?.toList().orEmpty() }

    /** The ledger as `CellProgress` reads it. */
    fun view(): CellLedgerView = if (!ready) CellLedgerView.EMPTY else CellLedgerView { records(it) }

    /** Cells held (with at least one live record) and live records. */
    val cells: Int get() = synchronized(lock) { byKey.size }

    /** Waits up to [ms] for [load] to end (a build included); true when it has. */
    fun awaitLoaded(ms: Long): Boolean = loaded.await(ms, TimeUnit.MILLISECONDS)

    // --- writing ---

    /**
     * Appends [r] (see the class comment); dropped (counted) while the ledger is not [ready]. T564: with no marks of its own it keeps
     * those of the live record it replaces (a walk's records say nothing of schemas).
     */
    fun append(r: CellRecord) {
        if (!ready) { droppedAppends.incrementAndGet(); return }
        synchronized(lock) {
            val marks = if (r.removed || r.schemas != null) null else liveLocked(r.key, r.version)?.schemas
            writeLocked(if (marks == null) r else r.withSchemas(marks))
        }
    }

    /** T564: under [lock], so that one cell's frames lie in the file in the order they were applied: [r] applied and queued. */
    private fun writeLocked(r: CellRecord) {
        val frame = CellLedgerFormat.frame(r)
        applyLocked(r, frame.size)
        if (unwritten.remove(r.id) && unwritten.isEmpty()) unwrittenSinceNs = 0L
        appends.incrementAndGet()
        queue.add(Op.Append(frame))
    }

    /** T565b: told of each cell whose record changes in its date or its schemas, under [lock] ([io.github.jasondorjeshort.dystopo.app.HeldPicks.recordChanged]). */
    @Volatile var onRecord: ((CellKey) -> Unit)? = null

    private fun liveLocked(key: CellKey, version: String): CellRecord? = byKey[key]?.firstOrNull { it.version == version }

    // --- T564: the tiles' schemas ---

    override fun mark(tileKey: String, schema: MapSchema) {
        if (!ready) {
            if ((state == STATE_LOADING || state == STATE_BUILDING) && earlyCount.get() < LATE_KEYS_MAX) { early.add(tileKey to schema); earlyCount.incrementAndGet() }
            if (ready) markEarly() // it became ready meanwhile, perhaps after its own look
            return
        }
        val (key, version) = cellOf(tileKey) ?: return
        if (key.route != AreaManifest.ROUTE_OSM || DirectSources.schemaOf(key.source) != null) return
        val (_, x, y) = AreaPins.tileOf(tileKey) ?: return
        synchronized(lock) { markLocked(key, version, x, y, schema) }
    }

    /** Under [lock]: tile [x], [y] of the live record of [key] at [version] marked [schema]; the record goes when that leaves it saying nothing. */
    private fun markLocked(key: CellKey, version: String, x: Int, y: Int, schema: MapSchema) {
        val rec = liveLocked(key, version)
        val marks = CellSchemas.with(rec?.schemas, key, x, y, schema)
        if (marks === rec?.schemas) return
        val r = (rec ?: CellRecord(key, version, 0L)).withSchemas(marks)
        if (marks == null && r.fetchedAtMs == 0L && r.failures == 0) {
            writeLocked(CellRecord(key, version, 0L, removed = true))
            return
        }
        applyLocked(r, CellLedgerFormat.recordBytes(r))
        unwritten += r.id
        if (unwrittenSinceNs == 0L) {
            unwrittenSinceNs = System.nanoTime().let { if (it == 0L) 1L else it }
            queue.add(Op.Marks)
        }
    }

    /** T564: the records of [unwritten] queued for the file, behind every frame queued before. */
    private fun queueMarks() = synchronized(lock) {
        for (id in unwritten.toList()) liveLocked(id.first, id.second)?.let(::writeLocked)
        unwritten.clear()
        unwrittenSinceNs = 0L
    }

    /** T564: the marks made before the ledger was ready. */
    private fun markEarly() {
        while (true) {
            val (k, s) = early.poll() ?: return
            earlyCount.decrementAndGet()
            mark(k, s)
        }
    }

    override fun schemaOf(tileKey: String): MapSchema? {
        val (key, version) = cellOf(tileKey) ?: return null
        if (key.route != AreaManifest.ROUTE_OSM) return null
        DirectSources.schemaOf(key.source)?.let { return it }
        val (_, x, y) = AreaPins.tileOf(tileKey) ?: return null
        return CellSchemas.at(synchronized(lock) { liveLocked(key, version) }?.schemas, key, x, y)
    }

    /**
     * T564 (`GET /areas/cells?id=` `schemas`): the map tiles of [cells] that the store holds ([held]: a cell's mask in the tile cache) by
     * schema, in all (`tiles`) and by zoom (`byZoom`). [cells] are the cell keys with the version their tiles are kept at.
     */
    fun schemaCounts(cells: Sequence<Pair<CellKey, String>>, held: (CellKey) -> Long): Map<String, Any?> {
        val byZoom = java.util.TreeMap<Int, java.util.TreeMap<MapSchema, Int>>()
        for ((key, version) in cells) {
            if (key.route != AreaManifest.ROUTE_OSM) continue
            val bySource = DirectSources.schemaOf(key.source)
            val marks = synchronized(lock) { liveLocked(key, version) }?.schemas
            Cells.forEachTile(key, held(key)) { x, y -> byZoom.getOrPut(key.z) { java.util.TreeMap() }.merge(bySource ?: CellSchemas.at(marks, key, x, y), 1) { a, b -> a + b } }
        }
        val all = java.util.TreeMap<MapSchema, Int>()
        for (m in byZoom.values) for ((s, n) in m) all.merge(s, n) { a, b -> a + b }
        fun named(m: Map<MapSchema, Int>) = m.entries.associate { it.key.key to it.value }
        return linkedMapOf("tiles" to named(all), "byZoom" to byZoom.entries.associate { "${it.key}" to named(it.value) })
    }
    // end T564

    /** Waits (up to [waitMs]) for every record appended so far to be written ([sync]: and synced). False on a timeout. */
    fun flush(waitMs: Long = 2_000, sync: Boolean = false): Boolean {
        if (writer == null) return true
        queueMarks() // T564
        val done = CountDownLatch(1)
        queue.add(Op.Flush(done, sync))
        return done.await(waitMs, TimeUnit.MILLISECONDS)
    }

    /** Under [lock]: [r] over the live records, as [CellLedgerFormat]'s resolution has it. */
    private fun applyLocked(r: CellRecord, bytes: Int) {
        val cur = byKey[r.key]
        val i = cur?.indexOfFirst { it.version == r.version } ?: -1
        if (ready) (if (i >= 0) cur!![i] else null).let { was -> // T565b: what ranks a copy, its date and its tiles' schemas
            if (r.removed || was == null || was.fetchedAtMs != r.fetchedAtMs || !(was.schemas ?: NO_MARKS).contentEquals(r.schemas ?: NO_MARKS)) onRecord?.invoke(r.key)
        }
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

    private fun clearLocked() {
        byKey.clear()
        unwritten.clear() // T564
        unwrittenSinceNs = 0L
        liveBytes = 0
        liveRecords = 0
    }

    // --- the index's hooks ---

    /**
     * T443b: [TileCache.onIndex]: a tile removed from the index takes its cell's record at its version off, when there is one.
     * T443j: a tile added while a build runs is kept for the build's end (a key the pass already walked by is not walked again).
     * T564: the tile's own mark goes, the marks of the cell's other tiles stay (in a record with fetched-at 0).
     */
    fun indexChanged(key: String, present: Boolean) {
        if (present) {
            if (state == STATE_BUILDING && lateCount.get() < LATE_KEYS_MAX && cellOf(key) != null) { lateKeys.add(key); lateCount.incrementAndGet() }
            return
        }
        if (!ready) return
        val k = cellOf(key) ?: return
        val (_, x, y) = AreaPins.tileOf(key) ?: return
        synchronized(lock) {
            val rec = liveLocked(k.first, k.second) ?: return
            if (rec.fetchedAtMs == 0L) { // never whole: only the mark
                if (rec.schemas != null) markLocked(rec.key, rec.version, x, y, MapSchema.UNKNOWN)
                return
            }
            removedByIndex.incrementAndGet()
            val left = CellSchemas.with(rec.schemas, rec.key, x, y, MapSchema.UNKNOWN)
            writeLocked(if (left == null) CellRecord(rec.key, rec.version, rec.fetchedAtMs, rec.failures, removed = true) else CellRecord(rec.key, rec.version, 0L, schemas = left))
        }
    }

    /** T443b: [TileCache.clearHooks]: every tile went, so every cell fact goes; the ledger stays ready and follows. T443j: a build starts over. */
    fun cleared(generation: Long) {
        clearEpoch.incrementAndGet()
        while (early.poll() != null) earlyCount.decrementAndGet() // T564
        synchronized(lock) { clearLocked() }
        if (ready) {
            val done = CountDownLatch(1)
            queue.add(Op.Rewrite(done))
            done.await(5, TimeUnit.SECONDS)
            synchronized(headLock) { writeHead(generation, generation) }
        }
    }

    override fun before(generation: Long, next: Long) = synchronized(headLock) {
        inFlight = generation to next // T443j
        val h = readHead() ?: return
        if (generation == h.first || generation == h.second) writeHead(generation, next)
    }

    override fun after(generation: Long) = synchronized(headLock) {
        if (inFlight?.second == generation) inFlight = null // T443j
        val h = readHead() ?: return
        if (h.second == generation) writeHead(generation, generation)
    }

    // --- the load ---

    /**
     * Reads the ledger once the index is whole (on a thread of its own; [TileCache.whenReady]): the live records, a torn tail cut;
     * then the rule ([follows]): following, it is [STATE_READY]; not (or a build cut short, its journal [buildFile] present), it is
     * built on this thread ([build]) and [STATE_BUILDING] until then. [generation] and [keys] are the index's (its snapshot's
     * generation, its entries), [scan] walks its keys ([TileCache.forEachTile]).
     */
    fun load(generation: () -> Long, keys: Int, scan: Scan) {
        val t0 = System.nanoTime()
        buildThread = Thread.currentThread()
        try {
            val read = readFile()
            val gen = generation()
            val head = synchronized(headLock) { readHead() }
            val follows = follows(head, gen, read.status)
            val journal = readJournal()
            lastLoad = linkedMapOf(
                "status" to read.status.name.lowercase(), "records" to read.records, "validBytes" to read.validBytes, "droppedBytes" to read.droppedBytes,
                "head" to head?.let { listOf(it.first, it.second) }, "generation" to gen, "follows" to follows, "journal" to journal?.json(), "ms" to (System.nanoTime() - t0) / 1_000_000,
            )
            if (follows) {
                // T443j: a journal beside a header that follows is a build that ended between its header and the journal's delete
                if (journal != null) buildFile.delete()
                if (read.status == CellLedgerFormat.Status.TORN_TAIL) RandomAccessFile(file, "rw").use { it.setLength(read.validBytes) } // T443's follow-up
                fileBytes = file.length()
                state = STATE_READY
                stateWhy = null
                startWriter()
                markEarly() // T564
                if (compactDue()) queue.add(Op.Compact)
            } else {
                val why = why(head, gen, read.status, journal)
                stateWhy = "$why; the ledger is built from the index (T443j)"
                state = STATE_BUILDING
                log("cell ledger: building, $why $lastLoad")
                build(why, keys, scan, read, journal, generation)
            }
            log("cell ledger: $state ${stateWhy ?: ""} ${lastRebuild?.json() ?: lastLoad}")
        } catch (_: Stopped) {
            log("cell ledger: the build stopped (the ledger was closed)")
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            lastRebuild?.let { it.phase = "failed" }
            state = STATE_FAILED
            log("cell ledger: the load failed", t)
        } finally {
            buildThread = null
            loaded.countDown()
        }
    }

    /** The live records of the file read into memory (a file not usable leaves none). */
    private fun readFile(): CellLedgerFormat.ReadResult {
        synchronized(lock) { clearLocked() }
        if (!file.isFile) return CellLedgerFormat.ReadResult(CellLedgerFormat.Status.EMPTY, 0, 0, 0, null)
        return BufferedInputStream(FileInputStream(file), 1 shl 16).use { input ->
            val r = CellLedgerFormat.read(CellLedgerSource { b, o, n -> input.read(b, o, n) }) { rec ->
                synchronized(lock) { applyLocked(rec, CellLedgerFormat.recordBytes(rec)) }
            }
            if (!r.usable) synchronized(lock) { clearLocked() }
            r
        }
    }

    private fun why(head: Pair<Long, Long>?, gen: Long, status: CellLedgerFormat.Status, journal: Journal?): String = when {
        journal != null -> "a build cut short at ${journal.pos ?: "its start"}"
        status == CellLedgerFormat.Status.NOT_A_LEDGER || status == CellLedgerFormat.Status.VERSION_MISMATCH -> "the file is ${status.name.lowercase()}"
        head == null && !file.isFile -> "no ledger"
        head == null -> "no header"
        else -> "the index is at generation $gen, the ledger follows ${head.first} (pending ${head.second})"
    }

    // --- T443j: the build ---

    /** T443j: the index's keys as the build walks them ([TileCache.forEachTile]: [between] between chunks, holding no lock). */
    fun interface Scan {
        fun run(between: () -> Unit, tile: TileCache.TileVisitor, other: (String) -> Unit)
    }

    /** T443j: the last download time (ms) of the area records holding tile z/x/y of [route]; 0 when none holds it. */
    fun interface Dater {
        fun at(route: String, z: Int, x: Int, y: Int): Long

        companion object {
            val NONE = Dater { _, _, _, _ -> 0L }
        }
    }

    /** T443j (debug builds): the build's sleeps, after each chunk of the scan and after each batch written. */
    data class Pace(val scanMs: Long, val writeMs: Long) {
        val on: Boolean get() = scanMs > 0 || writeMs > 0

        companion object {
            val NONE = Pace(0, 0)

            /** The pace kept in [f] (`<scanMs> <writeMs>`), or [NONE]. */
            fun read(f: File): Pace = runCatching {
                val p = f.readText().trim().split(' ').map { it.toLong() }
                Pace(p[0].coerceIn(0, 60_000), p[1].coerceIn(0, 60_000))
            }.getOrDefault(NONE)

            fun write(f: File, p: Pace) {
                if (!p.on) f.delete() else f.writeText("${p.scanMs} ${p.writeMs}\n")
            }
        }
    }

    /** T443j: a route's source, route and version (a tile key's prefix `<source>/<route>[@<version>]`), the shift of its cells. */
    private class Group(val source: String, val route: String, val version: String) {
        val shift = Cells.shift(route, Cells.MIN_CELL_ZOOM)
        fun prefix(): String = if (version.isEmpty()) "$source/$route" else "$source/$route@$version"
    }

    /**
     * T443j: a place in the build's order: [Cells.ORDER] (zoom, route, source, then the cell row and column) with the version
     * after the source, so one route's versions are walked one after the other. Written in the journal as tab-separated fields.
     */
    data class Pos(val z: Int, val route: String, val source: String, val version: String, val cy: Int, val cx: Int) : Comparable<Pos> {
        override fun compareTo(other: Pos): Int = compareValuesBy(this, other, { it.z }, { it.route }, { it.source }, { it.version }, { it.cy }, { it.cx })
        fun line(): String = listOf(z, route, source, version, cy, cx).joinToString("\t")
        override fun toString(): String = "$source/$route${if (version.isEmpty()) "" else "@$version"} z$z cell $cx,$cy"

        companion object {
            fun parse(fields: List<String>): Pos? = if (fields.size != 6) null else runCatching {
                Pos(fields[0].toInt(), fields[1], fields[2], fields[3], fields[4].toInt(), fields[5].toInt())
            }.getOrNull()
        }
    }

    /** T443j: the build's journal ([buildFile]): cells written, active ms so far, when it began, resumes, and the last cell written. */
    data class Journal(val written: Long, val ms: Long, val startedAt: Long, val resumes: Int, val pos: Pos?) {
        fun text(): String = "$JOURNAL_MAGIC\t1\t$written\t$ms\t$startedAt\t$resumes\n${pos?.line() ?: ""}\n"
        fun json(): Map<String, Any?> = linkedMapOf("written" to written, "ms" to ms, "startedAt" to startedAt, "resumes" to resumes, "position" to pos?.toString())

        companion object {
            fun parse(text: String): Journal? = runCatching {
                val lines = text.split('\n')
                val h = lines[0].split('\t')
                if (h.size != 6 || h[0] != JOURNAL_MAGIC || h[1] != "1") return null
                val pos = lines.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { Pos.parse(it.split('\t')) ?: return null }
                Journal(h[2].toLong(), h[3].toLong(), h[4].toLong(), h[5].toInt(), pos)
            }.getOrNull()
        }
    }

    /** T443j: the build's figures (`GET /areas/cells` `ledger.rebuild`; the keys in `docs/reference/android-online.md`). */
    class Build(val why: String, val keys: Int, val pace: Pace) {
        /** `scanning`, `writing`, `paused`, `done` or `failed`. */
        @Volatile var phase = "scanning"
        @Volatile var startedAt = 0L
        @Volatile var resumedFrom: String? = null
        @Volatile var resumes = 0
        @Volatile var keysScanned = 0L
        @Volatile var keysNotKept = 0L
        @Volatile var cellsFound = 0
        @Volatile var written = 0L
        @Volatile var skippedAsWritten = 0L
        @Volatile var position: String? = null
        @Volatile var batches = 0
        @Volatile var pauses = 0
        @Volatile var pausedNs = 0L
        /** The pause going on now (its start, [System.nanoTime]), or 0. */
        @Volatile var pausedSinceNs = 0L
        @Volatile var scanMs = 0L
        /** The scan's time inside its chunks, holding the cache's lock (the rest of [scanMs] is waiting for the lock and the pace). */
        @Volatile var scanLockedNs = 0L
        @Volatile var writeMs = 0L
        @Volatile var priorMs = 0L
        @Volatile var activeSinceNs = System.nanoTime()
        @Volatile var finishedMs: Long? = null
        @Volatile var heapBytes = 0L
        @Volatile var restarts = 0
        @Volatile var lateCells = 0
        @Volatile var fromAreas = 0L
        @Volatile var atBuildTime = 0L
        @Volatile var at = 0L

        /** Active ms across the whole build (the runs before a kill included), paused time not counted. */
        val buildMs: Long get() = finishedMs ?: run {
            val now = System.nanoTime()
            val pausing = pausedSinceNs.let { if (it == 0L) 0L else now - it }
            priorMs + (now - activeSinceNs - pausedNs - pausing) / 1_000_000
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "phase" to phase, "why" to why, "keys" to keys, "keysScanned" to keysScanned, "keysNotKept" to keysNotKept, "cells" to cellsFound,
            "written" to written, "position" to position, "resumedFrom" to resumedFrom, "skippedAsWritten" to skippedAsWritten, "resumes" to resumes,
            "batches" to batches, "pauses" to pauses, "pausedMs" to pausedNs / 1_000_000, "scanMs" to scanMs, "scanLockedMs" to scanLockedNs / 1_000_000, "writeMs" to writeMs, "buildMs" to buildMs,
            "heapBytes" to heapBytes, "restarts" to restarts, "lateCells" to lateCells, "fetchedAtFromAreas" to fromAreas, "fetchedAtBuildTime" to atBuildTime,
            "startedAt" to startedAt, "at" to at, "pace" to if (pace.on) mapOf("scanMs" to pace.scanMs, "writeMs" to pace.writeMs) else null,
        )
    }

    private class Stopped : RuntimeException()
    private class Restart : RuntimeException()

    /**
     * T443j: builds the ledger from the index ([scan]) on this thread, the file's one writer until it ends. A fresh build deletes the
     * header first (so a kill from there on never follows), empties the file and writes its journal; a build cut short ([journal]
     * over a usable file) keeps the records written and resumes after the journal's position. Each run scans the whole index (one
     * pass, nothing written), sorts its cells into the build's order ([Pos]) and appends the cells after the position in batches of
     * [batchCells]: each batch synced, then the journal. Between chunks and batches it pauses while [gate] is shut. A Clear starts it
     * over. At its end: the tiles added meanwhile, the header (following the index's generation, or the snapshot write in flight),
     * the journal deleted, then [STATE_READY] and the writer.
     */
    private fun build(why: String, keys: Int, scan: Scan, read: CellLedgerFormat.ReadResult, journal: Journal?, generation: () -> Long) {
        val b = Build(why, keys, pace())
        b.at = clock()
        lastRebuild = b
        var resumeFrom: Pos? = null
        var j: Journal
        if (journal != null && read.usable) {
            if (read.validBytes < CellLedgerFormat.HEADER_BYTES) FileOutputStream(file).use { it.write(CellLedgerFormat.header()); it.fd.sync() }
            else if (read.status == CellLedgerFormat.Status.TORN_TAIL) RandomAccessFile(file, "rw").use { it.setLength(read.validBytes) }
            resumeFrom = journal.pos
            j = journal.copy(resumes = journal.resumes + 1)
            writeJournal(j)
            b.resumedFrom = journal.pos?.toString()
            b.position = b.resumedFrom
        } else {
            j = startFresh(clock())
        }
        b.startedAt = j.startedAt
        b.resumes = j.resumes
        b.written = j.written
        b.priorMs = j.ms
        b.activeSinceNs = System.nanoTime()
        pauseIfShut(b, clearEpoch.get())
        while (true) {
            val epoch = clearEpoch.get()
            try {
                val (sorted, groups) = scanCells(b, scan, epoch)
                j = writeCells(b, sorted, groups, resumeFrom, j, epoch)
                break
            } catch (_: Restart) {
                b.restarts++
                j = startFresh(j.startedAt)
                resumeFrom = null
                b.written = 0
                b.position = null
                b.skippedAsWritten = 0
            }
        }
        // the tiles added while it ran, the header, the journal's end; then ready
        val late = writeLate(b)
        synchronized(headLock) {
            val f = inFlight
            if (f != null) writeHead(f.first, f.second) else generation().let { writeHead(it, it) }
        }
        buildFile.delete()
        b.finishedMs = b.buildMs
        b.phase = "done"
        fileBytes = file.length()
        state = STATE_READY
        stateWhy = null
        startWriter()
        // a tile added between the last drain and the state's change: through the writer now
        while (true) {
            val k = lateKeys.poll() ?: break
            val c = cellOf(k) ?: continue
            if (records(c.first).none { it.version == c.second }) { append(CellRecord(c.first, c.second, clock())); b.lateCells++ }
        }
        markEarly() // T564
        log("cell ledger: built, ${b.written} cells in ${b.buildMs} ms (${b.resumes} resumes, ${b.pauses} pauses, $late late)")
    }

    /** T443j: a fresh build: the header deleted first, then the file emptied, then the journal (nothing written yet). */
    private fun startFresh(startedAt: Long): Journal {
        synchronized(lock) { clearLocked() }
        synchronized(headLock) { headFile.delete() }
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { it.write(CellLedgerFormat.header()); it.fd.sync() }
        fileBytes = file.length()
        lateKeys.clear()
        lateCount.set(0)
        return Journal(0, 0, startedAt, 0, null).also { writeJournal(it) }
    }

    /**
     * T443j: the scan: every key of the index as its cell, packed in a long (the route's group, zoom, cell row and column), kept
     * in a growing array that is sorted and made unique whenever it reaches [SCAN_BUDGET_LONGS] (so the heap is about 8 bytes a
     * cell, not a key); then sorted into the build's order, the groups ranked by route, source and version. Nothing is written.
     */
    private fun scanCells(b: Build, scan: Scan, epoch: Int): Pair<LongArray, List<Group>> {
        val t0 = System.nanoTime()
        val p0 = b.pausedNs
        b.phase = "scanning"
        val groups = ArrayList<Group>()
        val byPrefix = HashMap<String, Int>()
        val fromIndex = IntArray(GROUPS_MAX) { UNKNOWN }
        var arr = LongArray(1 shl 14)
        var n = 0
        var last = Long.MIN_VALUE
        var scanned = 0L
        var notKept = 0L
        var chunkNs = 0L // the current chunk's first key (0: none yet)
        fun chunkEnd() {
            if (chunkNs != 0L) b.scanLockedNs += System.nanoTime() - chunkNs
            chunkNs = 0L
        }
        fun groupOf(prefix: String): Int {
            byPrefix[prefix]?.let { return it }
            val g = parseGroup(prefix)
            val id = if (g == null || groups.size >= GROUPS_MAX) NOT_KEPT else groups.size.also { groups += g }
            byPrefix[prefix] = id
            return id
        }
        fun add(g: Int, z: Int, cy: Int, cx: Int) {
            if (z > 31 || cx >= COORD_LIMIT || cy >= COORD_LIMIT) { notKept++; return }
            val v = (g.toLong() shl 53) or (z.toLong() shl 48) or (cy.toLong() shl 24) or cx.toLong()
            if (v == last) return
            last = v
            if (n == arr.size) {
                if (arr.size < SCAN_BUDGET_LONGS) arr = arr.copyOf(arr.size * 2)
                else {
                    n = sortUnique(arr, n)
                    if (n > arr.size / 2) arr = arr.copyOf(arr.size * 2)
                }
                b.heapBytes = maxOf(b.heapBytes, arr.size * 8L)
            }
            arr[n++] = v
        }
        val pace = b.pace.scanMs
        scan.run(
            {
                chunkEnd()
                b.keysScanned = scanned
                b.keysNotKept = notKept
                if (pace > 0) Thread.sleep(pace)
                pauseIfShut(b, epoch)
            },
            { ig, prefix, z, x, y ->
                if (chunkNs == 0L) chunkNs = System.nanoTime()
                scanned++
                var g = if (ig in fromIndex.indices) fromIndex[ig] else groupOf(prefix)
                if (g == UNKNOWN) { g = groupOf(prefix); fromIndex[ig] = g }
                if (g < 0) notKept++ else {
                    val s = if (z < Cells.MIN_CELL_ZOOM) 0 else groups[g].shift
                    add(g, z, y shr s, x shr s)
                }
            },
            { key ->
                if (chunkNs == 0L) chunkNs = System.nanoTime()
                scanned++
                val c = cellOf(key)
                val g = c?.let { groupOf(Group(it.first.source, it.first.route, it.second).prefix()) } ?: NOT_KEPT
                if (g < 0) notKept++ else add(g, c!!.first.z, c.first.cy, c.first.cx)
            },
        )
        chunkEnd()
        checkStop(epoch)
        n = sortUnique(arr, n)
        // the build's order: zoom (top bits), the group's rank (route, source, version), cell row, cell column; unsigned
        val order = groups.indices.sortedWith(compareBy({ groups[it].route }, { groups[it].source }, { groups[it].version }))
        val rank = IntArray(groups.size).also { r -> order.forEachIndexed { i, g -> r[g] = i } }
        val out = LongArray(n)
        for (i in 0 until n) {
            val v = arr[i]
            val z = ((v ushr 48) and 31)
            out[i] = ((z shl 59) or (rank[(v ushr 53).toInt()].toLong() shl 48) or (v and LOW48)) xor Long.MIN_VALUE
        }
        java.util.Arrays.sort(out)
        for (i in 0 until n) out[i] = out[i] xor Long.MIN_VALUE
        b.heapBytes = maxOf(b.heapBytes, arr.size * 8L + n * 8L)
        b.keysScanned = scanned
        b.keysNotKept = notKept
        b.cellsFound = n
        b.scanMs += (System.nanoTime() - t0 - (b.pausedNs - p0)) / 1_000_000
        return out to order.map { groups[it] }
    }

    /** T443j: the cells after [resumeFrom] appended in the build's order, a batch at a time (synced, then the journal); returns the last journal. */
    private fun writeCells(b: Build, sorted: LongArray, groups: List<Group>, resumeFrom: Pos?, start: Journal, epoch: Int): Journal {
        val t0 = System.nanoTime()
        val p0 = b.pausedNs
        b.phase = "writing"
        val now = clock()
        val d = runCatching { dater() }.onFailure { log("cell ledger: the area records' times did not read; the build's time instead", it) }.getOrDefault(Dater.NONE)
        fun posOf(v: Long): Pos {
            val g = groups[((v ushr 48) and 0x7FF).toInt()]
            return Pos((v ushr 59).toInt(), g.route, g.source, g.version, ((v ushr 24) and 0xFFFFFF).toInt(), (v and 0xFFFFFF).toInt())
        }
        var i0 = 0
        if (resumeFrom != null) while (i0 < sorted.size && posOf(sorted[i0]) <= resumeFrom) i0++
        b.skippedAsWritten = i0.toLong()
        var j = start
        val pace = b.pace.writeMs
        FileOutputStream(file, true).use { fos ->
            val out = BufferedOutputStream(fos, 1 shl 16)
            var inBatch = 0
            var lastPos: Pos? = start.pos
            fun commit() {
                out.flush()
                fos.fd.sync()
                fileBytes = file.length()
                j = j.copy(written = b.written, ms = b.buildMs, pos = lastPos)
                writeJournal(j)
                b.batches++
                b.position = lastPos?.toString()
                afterBatch?.invoke(b.batches)
            }
            for (i in i0 until sorted.size) {
                val v = sorted[i]
                val g = groups[((v ushr 48) and 0x7FF).toInt()]
                val z = (v ushr 59).toInt()
                val cy = ((v ushr 24) and 0xFFFFFF).toInt()
                val cx = (v and 0xFFFFFF).toInt()
                val key = CellKey(g.source, g.route, z, cx, cy)
                val s = key.shift
                val t = d.at(g.route, z, cx shl s, cy shl s)
                val r = CellRecord(key, g.version, if (t > 0) t else now)
                if (t > 0) b.fromAreas++ else b.atBuildTime++
                val frame = CellLedgerFormat.frame(r)
                out.write(frame)
                synchronized(lock) { applyLocked(r, frame.size) }
                b.written++
                lastPos = Pos(z, g.route, g.source, g.version, cy, cx)
                if (++inBatch >= batchCells) {
                    commit()
                    inBatch = 0
                    if (pace > 0) Thread.sleep(pace)
                    pauseIfShut(b, epoch)
                }
            }
            if (inBatch > 0) commit()
        }
        checkStop(epoch)
        b.writeMs += (System.nanoTime() - t0 - (b.pausedNs - p0)) / 1_000_000
        return j
    }

    /** T443j: records for the tiles added while the build ran whose cell and version have none (fetched now); synced. Returns how many. */
    private fun writeLate(b: Build): Int {
        var n = 0
        FileOutputStream(file, true).use { fos ->
            val out = BufferedOutputStream(fos, 1 shl 15)
            while (true) {
                val k = lateKeys.poll() ?: break
                val c = cellOf(k) ?: continue
                if (records(c.first).any { it.version == c.second }) continue
                val r = CellRecord(c.first, c.second, clock())
                val frame = CellLedgerFormat.frame(r)
                out.write(frame)
                synchronized(lock) { applyLocked(r, frame.size) }
                n++
            }
            out.flush()
            fos.fd.sync()
        }
        b.lateCells += n
        return n
    }

    /** T443j: waits while [gate] is shut (ADR 0071 §3; what was written is synced and journalled first), then checks for a stop or a Clear. */
    private fun pauseIfShut(b: Build, epoch: Int) {
        checkStop(epoch)
        if (gate.open) return
        val was = b.phase
        b.phase = "paused"
        b.pauses++
        val p0 = System.nanoTime()
        b.pausedSinceNs = p0
        log("cell ledger: the build paused (${gate.why()}) at ${b.position ?: "its start"}, ${b.written} cells written")
        try {
            while (!gate.open && !stopping) gate.awaitOpen()
        } catch (_: InterruptedException) {
            throw Stopped()
        } finally {
            b.pausedNs += System.nanoTime() - p0
            b.pausedSinceNs = 0L
            b.phase = was
        }
        log("cell ledger: the build goes on from ${b.position ?: "its start"}")
        checkStop(epoch)
    }

    private fun checkStop(epoch: Int) {
        if (stopping) throw Stopped()
        if (clearEpoch.get() != epoch) throw Restart()
    }

    private fun readJournal(): Journal? = if (!buildFile.isFile) null else runCatching { Journal.parse(buildFile.readText()) }.getOrNull()

    private fun writeJournal(j: Journal) {
        FileOutputStream(buildTmp).use { it.write(j.text().toByteArray()); it.fd.sync() }
        Files.move(buildTmp.toPath(), buildFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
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
                if (marksDueIn() == 0L) queueMarks() // T564: they follow what is queued already
                val op = queue.poll(minOf(if (dirty) SYNC_MS else 60_000L, marksDueIn() ?: 60_000L), TimeUnit.MILLISECONDS)
                when (op) {
                    null -> if (dirty) flushNow(sync = true)
                    Op.Marks -> {}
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

    /** T564: ms until marks waiting for the file are due there ([SYNC_MS] after the first); 0 when they are, null when none wait. */
    private fun marksDueIn(): Long? = unwrittenSinceNs.let { if (it == 0L) null else (SYNC_MS - (System.nanoTime() - it) / 1_000_000).coerceAtLeast(0L) }

    private fun compactDue(): Boolean = synchronized(lock) { fileBytes > 2 * (liveBytes + CellLedgerFormat.HEADER_BYTES) + compactSlack }

    /** The live records written into [tmpFile], synced and renamed over [file] (compaction, Clear). */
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

    /** Stops the writer (what it has queued is written first) and a build under way; the ledger reads on and appends nothing more. Tests, and a store let go. */
    fun close() {
        stopping = true
        buildThread?.let { if (it !== Thread.currentThread()) { it.interrupt(); it.join(2_000) } }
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
        val b = lastRebuild
        return linkedMapOf(
            "state" to state, "why" to stateWhy, "file" to file.name, "fileBytes" to fileBytes, "liveBytes" to bytes, "cells" to cells, "records" to records,
            "heapBytes" to cells * HEAP_PER_CELL, "buildMs" to b?.buildMs, "head" to readHead()?.let { mapOf("follows" to it.first, "pending" to it.second) },
            "appends" to appends.get(), "droppedAppends" to droppedAppends.get(), "flushes" to flushes.get(), "syncs" to syncs.get(),
            "compactions" to compactions.get(), "removedByIndex" to removedByIndex.get(),
            "marksWaiting" to synchronized(lock) { unwritten.size }, "marksEarly" to earlyCount.get(), // T564
            "load" to lastLoad, "rebuild" to b?.json(),
            "error" to lastError,
        )
    }

    companion object {
        private val NO_MARKS = ByteArray(0) // T565b
        const val STATE_LOADING = "loading"
        const val STATE_READY = "ready"
        const val STATE_BUILDING = "building"
        const val STATE_FAILED = "failed"
        const val STATE_CLOSED = "closed"

        /**
         * T443j: cells appended between two syncs and journal writes. A batch costs two syncs (the file, the journal) and is
         * about 100 kB of records, a few ms of work; a kill loses at most one batch's appends.
         */
        const val BUILD_BATCH = 4_096

        /**
         * T443j: the scan's array grows to this many longs (8 MB) before it is sorted and made unique in place; past it it grows
         * only when the distinct cells fill more than half of it (about 8 bytes a cell).
         */
        const val SCAN_BUDGET_LONGS = 1 shl 20

        /** T443j: tiles added during a build kept for its end at most (each a key's string); past it they wait for a walk to record their cells. */
        const val LATE_KEYS_MAX = 100_000

        /** T443j (debug builds): the file in `files/` holding the next builds' [Pace] (`POST /areas/ledger/build`). */
        const val PACE_FILE = "cells-build-pace"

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
        private const val JOURNAL_MAGIC = "DYCB"
        private const val TAG = "DystopoCells"
        private const val GROUPS_MAX = 2048
        private const val UNKNOWN = -2
        private const val NOT_KEPT = -1
        private const val COORD_LIMIT = 1 shl 24
        private const val LOW48 = (1L shl 48) - 1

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
            val t = AreaPins.tileOf(key) ?: return null
            if (key.count { it == '/' } != 4) return null
            return Cells.keyOf(key.substring(0, s1), route, t.first, t.second, t.third) to (if (at < 0) "" else rv.substring(at + 1))
        }

        /** T443j: a tile key's prefix `<source>/<route>[@<version>]` of a route kept here, or null. */
        private fun parseGroup(prefix: String): Group? {
            val s = prefix.indexOf('/')
            if (s <= 0 || prefix.indexOf('/', s + 1) >= 0) return null
            val rv = prefix.substring(s + 1)
            val at = rv.indexOf('@')
            val route = if (at < 0) rv else rv.substring(0, at)
            if (route !in ROUTES) return null
            return Group(prefix.substring(0, s), route, if (at < 0) "" else rv.substring(at + 1))
        }

        /** Sorts the first [n] of [a] and drops repeats; returns how many are left. */
        private fun sortUnique(a: LongArray, n: Int): Int {
            if (n == 0) return 0
            java.util.Arrays.sort(a, 0, n)
            var m = 1
            for (i in 1 until n) if (a[i] != a[m - 1]) a[m++] = a[i]
            return m
        }

        /**
         * T443j: a record's last download time as the record keeps it: its creation plus the time its downloads took (an Update
         * keeps the creation time, so this is never later than the truth: S1's age rule may call a cell stale early, never late),
         * or the save of its cursor when that is later; 0 when it knows none.
         */
        fun lastDownloadAt(createdAt: Long, downloadMs: Long?, cursorSavedAt: Long?): Long =
            maxOf(if (createdAt > 0) createdAt + (downloadMs ?: 0L) else 0L, cursorSavedAt ?: 0L)

        /**
         * T443j: a [Dater] over covers and their last download times: a tile takes the oldest time of the covers holding it (a
         * cell another area downloaded first keeps that age), 0 when none does.
         */
        fun areaDater(areas: List<Pair<AreaPins, Long>>): Dater {
            val live = areas.filter { it.second > 0 && !it.first.isEmpty }
            if (live.isEmpty()) return Dater.NONE
            return Dater { _, z, x, y ->
                var best = 0L
                for ((p, t) in live) if ((best == 0L || t < best) && p.contains(z, x, y)) best = t
                best
            }
        }

        /**
         * T443j: the phone's [Dater]: every area record kept as tiles (not a map's), its pinned cover ([Areas.pinCover]) and its last
         * download (T443c: the want's real one, the ledger's fetched-at its walk wrote, `Areas.lastDownloadAt`; else [lastDownloadAt]).
         */
        fun areasDater(): Dater {
            val areas = io.github.jasondorjeshort.dystopo.app.areas.Areas
            return areaDater(areas.all().filter { it.pack == null }.map { r ->
                AreaPins(listOf(areas.pinCover(r.heldArea))) to areas.lastDownloadAt(r)
            })
        }
    }
}
