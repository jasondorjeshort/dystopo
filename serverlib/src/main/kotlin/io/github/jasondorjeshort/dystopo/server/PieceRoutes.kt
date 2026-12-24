package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpExchange
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The server's ready routing pieces (T582, ADR 0089 item 11): one z11 map block's trail graph, built from a pack in `out/`, for
 * a phone that holds the same tiles. The wire contract a client is built from is `docs/SERVER.md` › Ready routing pieces.
 *
 * - `GET /route/piece?x=&y=&key=`: the piece of z11 tile `x`/`y` whose [PieceKey] is `key`.
 *   - 200, `application/octet-stream`: the graph file (`DYSG`), its fingerprint the key.
 *   - 202, JSON `state: building`, `ahead` (pieces before it), `retryAfterS` and `Retry-After`: queued now or before, or the
 *     square's tiles are not hashed yet and [PieceStore.MAX_HASHING] others are being hashed, so a later ask may get `none`. The
 *     answer never waits for the build.
 *   - 404, JSON with `state`: `none` (not this one: `why` is `outside`, no pack has map tiles there, `key`, the packs there
 *     have other tiles, their keys under `have`, or `off`, the server's `pieces` is false), or `failed` (`error`; not tried again before the next pass or start). A
 *     server from before T582 answers a 404 without `state`.
 *   - 429 with `Retry-After`, `state: busy`: [PieceStore.maxQueued] pieces are waiting. 400: bad numbers or no key. 405: not a GET.
 *   Only a 200 may be kept, by the client that asked (a key names one content for good; a shared cache could hand it to a caller without the token); every other answer is `no-store`.
 * - `GET /route/status` has [PieceStore.status] under `pieces`.
 *
 * Who may ask is who may ask for a route: the gate treats `/route/...` alike (open without users, any known token with them).
 * A build starts only for a square of a pack held here and the very key its tiles have, so nobody can make the server build
 * what its own pass would not, or more than once.
 */
object PieceRoutes {
    private val stores = ConcurrentHashMap<String, PieceStore>()

    /** The one store of [live]'s `out/`. */
    fun pieces(live: LiveTiles): PieceStore = stores.computeIfAbsent(live.outDir.absoluteFile.path) {
        PieceStore(live.outDir, passes = { live.catalog.buildGraphs }, graphPass = { live.catalog.graphState(packs = false)["state"] == "running" })
    }

    /** Tests: [store] answers for its `out/` from now on. */
    internal fun use(store: PieceStore) { stores[store.outDir.absoluteFile.path] = store }

    /** Runs [build] (a `/build` job) with the pieces' pass of [live] waiting; what is asked for is still built. */
    fun pausing(live: LiveTiles, build: () -> Unit) {
        val store = pieces(live)
        store.builds.incrementAndGet()
        try { build() } finally { store.builds.decrementAndGet() }
    }

    /** Answers `/route/piece`; false for any other path. */
    fun handle(ex: HttpExchange, live: LiveTiles): Boolean {
        if (ex.requestURI.path != "/route/piece") return false
        if (ex.requestMethod != "GET") return reply(ex, 405, mapOf("error" to "method ${ex.requestMethod} not allowed on /route/piece"))
        val q = ServeMapOptions.query(ex.requestURI.rawQuery)
        val x = q["x"]?.toIntOrNull()?.takeIf { it in 0 until SIDE }
        val y = q["y"]?.toIntOrNull()?.takeIf { it in 0 until SIDE }
        val key = q["key"]?.takeIf { KEY.matches(it) }
        if (x == null || y == null || key == null) return reply(ex, 400, mapOf("error" to "x and y (a z11 tile, 0 to ${SIDE - 1}) and key (the piece's key) required"))
        val square = linkedMapOf<String, Any?>("x" to x, "y" to y, "key" to key)
        return when (val a = pieces(live).ask(x, y, key)) {
            is PieceStore.Answer.Ready -> reply(ex, 200, "application/octet-stream", a.bytes)
            is PieceStore.Answer.Building -> {
                ex.responseHeaders.add("Retry-After", a.retryAfterS.toString())
                reply(ex, 202, mapOf("state" to "building") + square + mapOf("ahead" to a.ahead, "retryAfterS" to a.retryAfterS))
            }
            is PieceStore.Answer.Busy -> {
                ex.responseHeaders.add("Retry-After", a.retryAfterS.toString())
                reply(ex, 429, mapOf("error" to "${a.queued} pieces are waiting to be built; try again later", "state" to "busy") + square + mapOf("retryAfterS" to a.retryAfterS))
            }
            is PieceStore.Answer.None ->
                if (a.have.isEmpty()) none(ex, square, "outside", "no offline map here has map tiles in this square")
                else none(ex, square, "key", "not this one: the offline maps here have other tiles in this square", a.have)
            is PieceStore.Answer.Off -> none(ex, square, "off", "this server gives no routing pieces")
            is PieceStore.Answer.Failed -> reply(ex, 404, mapOf("error" to "the piece could not be built: ${a.error}", "state" to "failed") + square)
        }
    }

    private fun none(ex: HttpExchange, square: Map<String, Any?>, why: String, error: String, have: List<String> = emptyList()) =
        reply(ex, 404, mapOf("error" to error, "state" to "none") + square + mapOf("why" to why, "have" to have))

    private const val SIDE = 1 shl PartitionedGraphBuild.ZOOM

    /** Any later key's form too: a key this server cannot make is "not this one", not a bad request. */
    private val KEY = Regex("[0-9A-Za-z-]{1,64}")

    private fun reply(ex: HttpExchange, status: Int, body: Map<String, Any?>): Boolean =
        reply(ex, status, "application/json", (JsonWriter.write(body) + "\n").toByteArray())

    private fun reply(ex: HttpExchange, status: Int, type: String, bytes: ByteArray): Boolean {
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Access-Control-Allow-Origin", "*")
        ex.responseHeaders.add("Cache-Control", if (status == 200) "private, max-age=31536000, immutable" else "no-store")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
        return true
    }
}

/**
 * The pieces of the packs in [outDir], without HTTP. A pack's lie in `<vector archive>-pieces/` beside it, one file
 * `<x>-<y>-<key>.idx` a square, so a piece is found by its name alone, also after a restart.
 *
 * - **What a piece is built from** is one read of the pack's own tiles of the square ([Pack.read]): the key is made of those
 *   bytes and the piece of the same bytes, by the calls the phone makes ([PieceKey.of], [PartitionedGraphBuild.ownHeights],
 *   [PartitionedGraphBuild.partition]), its source name `piece-<x>-<y>` and its build time 0. A pack replaced or deleted
 *   under a build ([Pack.changed]) leaves nothing behind: the piece is dropped and the next ask is answered from what is there.
 * - **One at a time**, on one low-priority thread: first what was asked for, in order and each once, then the pass ([fill]).
 * - **The pass** builds every whole square of every pack ([Block.whole]: a square the pack holds only partly is never what a
 *   phone fetched from here, so it waits for an ask), newest pack first, and hashes the others. It runs after each graph pass of
 *   the catalog (start, refresh) and after a `/build` job, and waits between two squares while a graph pass or a `/build` job
 *   runs. A pack it finished is marked ([MARK]) with its archives' sizes and times and the key of every square, so after a restart neither the
 *   pass nor an ask reads its tiles.
 * - **An ask hashes** a square whose key is not known (no finished pass yet), at most [MAX_HASHING] squares at once in the whole
 *   server; past that the ask is told to come back, so asks with junk keys cannot take the server's threads.
 * - **Switches:** [enabled] off (`pieces: false`), nothing is built, hashed or served. [passes] off (`buildGraphs: false`), no pass:
 *   a piece is built when it is asked for. Either way what a gone pack or a killed server left is deleted at start and refresh.
 * - **On disk** a piece is written to a `.part` file, synced and renamed. A square has one file: a new one replaces the older key's.
 */
class PieceStore(
    val outDir: File,
    /** Asked pieces that may wait; a further one is told to come back. */
    val maxQueued: Int = 512,
    /** Runs around each build (tests hold or fail one there). */
    private val beforeBuild: (x: Int, y: Int) -> Unit = { _, _ -> },
    /** Runs before a finished piece gets its name (tests replace the pack or stop there). */
    private val beforeRename: (File) -> Unit = {},
    /** Runs before an ask hashes a square (tests hold it there). */
    private val beforeHash: () -> Unit = {},
    /** Whether [fill] may build ([PackCatalog.buildGraphs]). */
    private val passes: () -> Boolean = { true },
    /** Whether the catalog's graph pass is running: the pass here waits. */
    private val graphPass: () -> Boolean = { false },
) {
    /** The server's `pieces`. */
    @Volatile var enabled = true

    /** The `/build` jobs running ([PieceRoutes.pausing]): the pass here waits. */
    val builds = AtomicInteger()


    sealed interface Answer {
        class Ready(val bytes: ByteArray) : Answer
        class Building(val ahead: Int, val retryAfterS: Int) : Answer
        class Busy(val queued: Int, val retryAfterS: Int) : Answer
        /** Not this one; [have]: the keys of the packs that have tiles there. */
        class None(val have: List<String>) : Answer
        class Failed(val error: String) : Answer
        /** [enabled] is off. */
        data object Off : Answer
    }

    /** One square's tiles as read from a pack, and their key. [whole]: what `/osm` and `/dem` give a phone there is all this pack's. */
    class Block(val x: Int, val y: Int, val zoom: Int, val map: Map<Long, ByteArray>, val heightZoom: Int, val heights: Map<Pair<Int, Int>, ByteArray>, val key: String, val whole: Boolean)

    /** One pack as it lies on the disk now; another size or time of either archive is another [Pack]. */
    class Pack(val vector: File, val dem: File?) {
        val stamp = stamp()
        private val map = LiveTiles.Pack(vector)
        private val heights = dem?.let { LiveTiles.Pack(it) }
        private val header = map.reader.header
        private val profile = map.reader.metadata()

        /** How the pack's graph is read too ([RoutingGraphBuilder.build] of an archive). */
        private val openMapTiles = PackPrecedence.vectorProfile(profile) == VectorProfile.OPENMAPTILES
        private val drive = RoutingGraphBuilder.driveCapable(profile)
        private val zoom = minOf(header.maxZoom, RoutingGraphBuilder.MAX_ZOOM)

        /** The keys known, by square; null: no map tile there. */
        val keys = ConcurrentHashMap<Pair<Int, Int>, Lazy<String?>>()
        val modified = maxOf(vector.lastModified(), dem?.lastModified() ?: 0L)
        val dir = dirOf(vector)

        /** Its pass is finished ([MARK]), as last read or written: the status asks this, not the file. */
        @Volatile var complete = false

        private fun stamp() = listOf(vector, dem).joinToString("|") { f -> if (f == null) "-" else "${f.length()}:${f.lastModified()}" }
        fun changed() = stamp() != stamp

        private fun range(a: Double, b: Double) = Math.floor(a).toInt().coerceIn(0, SIDE - 1)..(Math.ceil(b).toInt() - 1).coerceIn(0, SIDE - 1)
        private val xs = range(WebMercator.lonToX(header.minLon, Z), WebMercator.lonToX(header.maxLon, Z))
        private val ys = range(WebMercator.latToY(header.maxLat, Z), WebMercator.latToY(header.minLat, Z))

        /** The squares its bounds touch, row by row. */
        fun squares(): Sequence<Pair<Int, Int>> = if (zoom < Z) emptySequence() else ys.asSequence().flatMap { y -> xs.asSequence().map { it to y } }
        fun touches(x: Int, y: Int) = zoom >= Z && x in xs && y in ys

        /** Whether every map tile of the square would be the pack's own on `/osm`, not merged with the public one at the pack's edge (no tile read). */
        fun inside(x: Int, y: Int) = PieceKey.tiles(x, y, zoom).let { listOf(it.first(), it.last()) }.all { (tx, ty) -> map.complete(zoom, tx, ty) }

        fun key(x: Int, y: Int): String? = keys.computeIfAbsent(x to y) { lazy { read(x, y)?.key } }.value

        /** The square's tiles, or null when the pack has no map tile there. */
        fun read(x: Int, y: Int): Block? {
            val tiles = PieceKey.tiles(x, y, zoom)
            val held = LinkedHashMap<Long, ByteArray>()
            for ((tx, ty) in tiles) map.tile(zoom, tx, ty)?.let { held[TileIds.fromZxy(zoom, tx, ty)] = it }
            if (held.isEmpty()) return null
            val hz = PieceKey.heightZoom(x, y, heights?.reader?.header?.maxZoom) { z, tx, ty -> heights!!.has(z, tx, ty) }
            val ele = LinkedHashMap<Pair<Int, Int>, ByteArray>()
            if (heights != null) for ((tx, ty) in PieceKey.tiles(x, y, hz)) heights.tile(hz, tx, ty)?.let { ele[tx to ty] = it }
            val key = PieceKey.of(
                x, y, zoom, { tx, ty -> held[TileIds.fromZxy(zoom, tx, ty)]?.let(TileHash::map) }, hz, { tx, ty -> ele[tx to ty]?.let(TileHash::elevation) },
                openMapTiles, drive,
            )
            val whole = held.size == tiles.size && inside(x, y) && (heights == null || ele.size == PieceKey.tiles(x, y, hz).size)
            return Block(x, y, zoom, held, hz, ele, key, whole)
        }

        fun build(b: Block): PartitionedGraphBuild.Piece {
            val sampler = if (b.heights.isEmpty()) null else PartitionedGraphBuild.ownHeights(b.x, b.y, b.heightZoom, demDecoder) { _, tx, ty -> b.heights[tx to ty] }
            return PartitionedGraphBuild(sampler).partition(b.zoom, b.x, b.y, b.map.keys.toList(), "piece-${b.x}-${b.y}", b.key, 0L, openMapTiles, drive) { z, tx, ty -> b.map[TileIds.fromZxy(z, tx, ty)] }
        }
    }

    private class Job(val pack: Pack, val x: Int, val y: Int, val key: String)

    private val open = ConcurrentHashMap<String, Pack>()
    private val failures = ConcurrentHashMap<String, String>()
    private val asks = ConcurrentHashMap<String, AtomicLong>()
    private val hashing = Semaphore(MAX_HASHING)
    private val lock = Any()
    private val queue = LinkedHashMap<String, Job>()
    private var current: String? = null
    private var running = false
    private var fillWanted = false
    @Volatile private var filling: String? = null
    @Volatile private var built = 0
    @Volatile private var lastMs = 0L
    @Volatile private var meanMs = 2_000.0
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-pieces").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** The packs with a vector archive, as [RoutePlanner.packs] groups them. */
    private fun packs(): List<Pack> {
        val names = (outDir.list()?.toList() ?: emptyList()).filter { !it.startsWith(".") && it.endsWith(".pmtiles") }
        val now = PackNames.group(names).mapNotNull { set ->
            val vector = File(outDir, set.vector ?: return@mapNotNull null)
            open.compute(vector.path) { _, old ->
                val dem = set.dem?.let { File(outDir, it) }
                old?.takeIf { it.dem == dem && !it.changed() }
                    ?: runCatching { Pack(vector, dem) }.getOrNull()?.also { p -> marked(p)?.let { p.keys.putAll(it); p.complete = true } }
            }
        }
        open.keys.retainAll(now.map { it.vector.path }.toSet())
        return now
    }

    /** The piece of square ([x], [y]) with [key], or why there is none yet; asks for it when a pack here has that key. */
    fun ask(x: Int, y: Int, key: String): Answer {
        val a = answer(x, y, key)
        asks.computeIfAbsent(a.javaClass.simpleName.lowercase()) { AtomicLong() }.incrementAndGet()
        return a
    }

    private fun answer(x: Int, y: Int, key: String): Answer {
        if (!enabled) return Answer.Off
        val there = packs().filter { it.touches(x, y) }
        // By its name: the key says what is in it, so this needs no tile read, and holds for a pack replaced since.
        for (p in there) load(p.dir, x, y, key)?.let { return Answer.Ready(it) }
        val have = LinkedHashSet<String>()
        for (p in there) {
            val known = p.keys[x to y]?.takeIf { it.isInitialized() }
            val k = if (known != null) known.value else {
                // The tiles are read and hashed on this request's thread: a few at once, whoever asks, and the rest come back.
                if (!hashing.tryAcquire()) return Answer.Building(synchronized(lock) { queue.size }, HASH_RETRY_S)
                try { beforeHash(); runCatching { p.key(x, y) }.getOrNull() } finally { hashing.release() }
            }
            if (k == null) continue
            if (k == key) return failures[key]?.let { Answer.Failed(it) } ?: enqueue(Job(p, x, y, key))
            have += k
        }
        return Answer.None(have.toList())
    }

    private fun enqueue(job: Job): Answer = synchronized(lock) {
        if (current == job.key) return Answer.Building(0, retryS(1))
        if (job.key !in queue) {
            if (queue.size >= maxQueued) return Answer.Busy(queue.size, MAX_RETRY_S)
            queue[job.key] = job
            wake()
        }
        val ahead = queue.keys.indexOf(job.key) + if (current != null) 1 else 0
        Answer.Building(ahead, retryS(ahead + 1))
    }

    private fun retryS(builds: Int) = Math.ceil(builds * meanMs / 1000).toInt().coerceIn(1, MAX_RETRY_S)

    /** Queues a pass over every pack ([PieceStore]), only its clearing up when [enabled] or [passes] is off; one asked for while another runs follows it. Never waits. */
    fun fill() = synchronized(lock) { fillWanted = true; wake() }

    /** Whether nothing is being built or waiting (tests). */
    fun idle(): Boolean = synchronized(lock) { !running }

    private fun wake() {
        if (running) return
        running = true
        worker.execute(::work)
    }

    private fun work() {
        var pass: Iterator<() -> Unit>? = null
        while (true) {
            val job = synchronized(lock) {
                queue.keys.firstOrNull()?.let { queue.remove(it) }?.also { current = it.key }
                    ?: run {
                        if (pass == null && fillWanted) { fillWanted = false; pass = steps().iterator() }
                        if (pass == null) { running = false; return }
                        null
                    }
            }
            if (job == null && (builds.get() > 0 || graphPass())) { Thread.sleep(PAUSE_MS); continue } // an ask waits no longer than this
            try {
                if (job != null) make(job.pack, job.x, job.y, job.key)
                else if (pass!!.hasNext()) pass!!.next()()
                else { pass = null; filling = null }
            } catch (_: Throwable) {
                // A step that failed outside a build (a folder that cannot be listed): the pass ends, the asks go on.
                if (job == null) { pass = null; filling = null }
            } finally {
                synchronized(lock) { current = null }
            }
        }
    }

    /** Builds the piece of [key], unless the pack no longer has it; false when the build failed. Reads the tiles again when [block] is null. */
    private fun make(p: Pack, x: Int, y: Int, key: String, block: Block? = null): Boolean {
        try {
            val file = File(p.dir, "$x-$y-$key.idx")
            if (load(p.dir, x, y, key) != null) return true
            beforeBuild(x, y)
            val t0 = System.nanoTime()
            val b = block ?: p.read(x, y)
            if (p.changed()) return true
            if (b?.key != key) {
                // Other tiles under the same size and time: what is remembered of this pack goes, its mark too, so the next ask
                // hashes the tiles there are and is told "none", not "building" for ever.
                File(p.dir, MARK).delete()
                open.remove(p.vector.path, p)
                return true
            }
            val piece = p.build(b)
            write(p, file, piece.file)
            for (f in files(p.dir)) if (f.x == x && f.y == y && f.key != key) f.file.delete()
            lastMs = (System.nanoTime() - t0) / 1_000_000
            meanMs = if (built == 0) lastMs.toDouble() else meanMs * 0.8 + lastMs * 0.2
            built++
            return true
        } catch (e: Throwable) {
            // Never fatal to the server, an OutOfMemoryError included (as the graph pass); a pack gone or replaced is no failure of the piece.
            if (!p.changed()) failures[key] = e.message ?: e.toString()
            return false
        }
    }

    /** A complete file or none: a server killed at any point leaves at most a `.part`. Nothing for a pack that changed meanwhile. */
    private fun write(p: Pack, file: File, bytes: ByteArray) {
        if (p.changed()) return
        p.dir.mkdirs()
        val part = Http.partFile(file)
        try {
            FileOutputStream(part).use { it.write(bytes); it.fd.sync() }
            beforeRename(part)
            if (p.changed()) return
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            if (File.separatorChar != '\\') FileChannel.open(p.dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } finally {
            part.delete()
            p.dir.takeIf { !p.vector.isFile }?.delete() // made for a pack deleted meanwhile; only an empty folder goes
        }
    }

    /** The stored piece, checked by its own checksums; a damaged one is deleted, so this ask or the next builds it again. */
    private fun load(dir: File, x: Int, y: Int, key: String): ByteArray? {
        val file = File(dir, "$x-$y-$key.idx")
        if (!FILE.matches(file.name) || !file.isFile) return null
        val bytes = runCatching { Files.readAllBytes(file.toPath()) }.getOrNull() ?: return null
        val good = runCatching {
            val a = GraphTileFile.open(bytes)
            a.source.fingerprint == key && a.fileBytes == bytes.size.toLong() && a.entries.all { a.tile(it.x, it.y) != null }
        }.getOrDefault(false)
        if (!good) file.delete()
        return bytes.takeIf { good }
    }

    /** The pass, a square a step, so an asked piece never waits for more than one. */
    private fun steps(): Sequence<() -> Unit> = sequence {
        failures.clear()
        yield { sweep() }
        if (!enabled || !passes()) return@sequence
        for (p in packs().sortedByDescending { it.modified }) {
            filling = p.vector.name
            if (p.squares().none()) continue
            p.complete = marked(p) != null
            if (p.complete) continue
            var failed = 0
            for ((x, y) in p.squares()) yield {
                // A replaced pack is left where it stands: its own pass follows its build, or the next refresh.
                try {
                    if (!p.changed()) p.read(x, y).takeIf { !p.changed() }.let { b ->
                        p.keys[x to y] = lazyOf(b?.key)
                        if (b != null && b.whole) { synchronized(lock) { current = b.key }; if (!make(p, x, y, b.key, b)) failed++ }
                    }
                } catch (e: Exception) { // a tile that cannot be read: the other squares go on
                    failed++
                    if (!p.changed()) failures["${p.vector.name} $x/$y"] = e.message ?: e.toString()
                }
            }
            yield { finish(p, failed) }
        }
    }

    /** The end of a pack's pass: files of other tiles go, and the pack is marked when every whole square has its piece. */
    private fun finish(p: Pack, failed: Int) {
        if (p.changed()) return
        val keep = files(p.dir).filter { f -> (f.key == p.key(f.x, f.y)).also { if (!it) f.file.delete() } }
        if (failed > 0 || p.changed()) return
        p.dir.mkdirs()
        val part = Http.partFile(File(p.dir, MARK))
        part.writeText(mark(p) + "${keep.size}\n" + p.squares().joinToString("") { (x, y) -> "$x $y ${p.key(x, y) ?: "-"}\n" })
        Files.move(part.toPath(), File(p.dir, MARK).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        p.complete = true
    }

    /**
     * What a mark is good for: these archives, and everything that turns a key without them: the graph file's version, the key's
     * layout ([PieceKey.PREFIX]) and the tile hash's ([TileHash.VERSION]). Then the number of pieces, and a line a square: `x y key`, or `-`.
     */
    private fun mark(p: Pack) = "v${GraphTileFile.VERSION} ${PieceKey.PREFIX} h${TileHash.VERSION} ${p.stamp}\n"

    /** The keys of [p]'s squares from its mark; null when it has none that holds, or fewer pieces than counted (a folder emptied by hand). */
    private fun marked(p: Pack): Map<Pair<Int, Int>, Lazy<String?>>? {
        val text = runCatching { File(p.dir, MARK).readText() }.getOrNull()?.takeIf { it.startsWith(mark(p)) } ?: return null
        val lines = text.trim().lines()
        if (files(p.dir).size < (lines.getOrNull(1)?.toIntOrNull() ?: return null)) return null
        return lines.drop(2).associate { l ->
            val (x, y, key) = l.split(' ').takeIf { it.size == 3 } ?: return null
            ((x.toIntOrNull() ?: return null) to (y.toIntOrNull() ?: return null)) to lazyOf(key.takeIf { it != "-" })
        }
    }

    /** What a killed server left half written, and the folders of packs that are gone. Only this class's own files are deleted, and a folder only when nothing else is in it. */
    private fun sweep() {
        for (dir in outDir.listFiles { f -> f.isDirectory && f.name.endsWith(DIR_SUFFIX) } ?: return) {
            parts(dir)
            if (File(outDir, dir.name.removeSuffix(DIR_SUFFIX) + ".pmtiles").isFile) continue
            for (f in files(dir)) f.file.delete()
            File(dir, MARK).delete()
            dir.delete()
        }
    }

    /** The `.part` files no living writer has: this process writes only on the thread this runs on (a container's server always has the same id). */
    private fun parts(dir: File) {
        for (f in dir.listFiles().orEmpty()) {
            val pid = PART.matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            if (pid == ProcessHandle.current().pid() || !ProcessHandle.of(pid).isPresent) f.delete()
        }
    }

    private class Stored(val file: File, val x: Int, val y: Int, val key: String)

    private fun files(dir: File): List<Stored> = dir.listFiles().orEmpty().mapNotNull { f ->
        FILE.matchEntire(f.name)?.destructured?.let { (x, y, key) -> Stored(f, x.toIntOrNull() ?: return@mapNotNull null, y.toIntOrNull() ?: return@mapNotNull null, key) }
    }

    /** For `/route/status`: `enabled`, `state` (`idle`, `building`), `paused` (the pass waits for a build or a graph pass), `pass` (the pack it is at), `queued`, `built` since start, timings, `asks` by answer, `failed`, and per pack its pieces. */
    fun status(): Map<String, Any?> {
        val (state, queued) = synchronized(lock) { (if (running) "building" else "idle") to queue.size }
        return linkedMapOf(
            "enabled" to enabled, "state" to state, "paused" to (filling != null && (builds.get() > 0 || graphPass())), "pass" to filling, "queued" to queued, "maxQueued" to maxQueued, "built" to built, "lastMs" to lastMs, "meanMs" to if (built == 0) null else Math.round(meanMs),
            "asks" to asks.mapValues { it.value.get() }.toSortedMap(), "failed" to failures.toSortedMap(),
            "packs" to packs().map { p ->
                val f = files(p.dir)
                linkedMapOf("vector" to p.vector.name, "dir" to p.dir.name, "pieces" to f.size, "bytes" to f.sumOf { it.file.length() }, "complete" to p.complete)
            },
        )
    }

    companion object {
        private const val Z = PartitionedGraphBuild.ZOOM
        private const val SIDE = 1 shl Z

        /** Squares hashed at once on the request threads. */
        const val MAX_HASHING = 2
        private const val HASH_RETRY_S = 2
        private const val PAUSE_MS = 200L
        private const val MAX_RETRY_S = 60
        private const val DIR_SUFFIX = "-pieces"

        /** Written when a pack's pass ended with every piece in place ([mark]). */
        const val MARK = "complete.txt"
        private val FILE = Regex("(\\d{1,4})-(\\d{1,4})-(p\\d{1,3}-[0-9a-f]{32})\\.idx")
        private val PART = Regex(".+\\.(\\d+)-\\d+\\.part")

        /** Where the pieces of [vector] lie: `rainier-outdoors-pieces/` beside `rainier-outdoors.pmtiles`. */
        fun dirOf(vector: File): File = File(vector.absoluteFile.parentFile, vector.name.removeSuffix(".pmtiles") + DIR_SUFFIX)
    }
}
