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
import java.util.concurrent.atomic.AtomicLong

/**
 * The server's ready routing pieces (T582, ADR 0089 item 11): one z11 map block's trail graph, built from a pack in `out/`, for
 * a phone that holds the same tiles. The wire contract a client is built from is `docs/SERVER.md` › Ready routing pieces.
 *
 * - `GET /route/piece?x=&y=&key=`: the piece of z11 tile `x`/`y` whose [PieceKey] is `key`.
 *   - 200, `application/octet-stream`: the graph file (`DYSG`), its fingerprint the key.
 *   - 202, JSON `state: building`, `ahead` (pieces before it), `retryAfterS` and `Retry-After`: queued now or before. The answer
 *     never waits for the build.
 *   - 404, JSON with `state`: `none` (not this one: `why` is `outside`, no pack has map tiles there, or `key`, the packs there
 *     have other tiles, their keys under `have`), or `failed` (`error`; not tried again before the next pass or start). A
 *     server from before T582 answers a 404 without `state`.
 *   - 429 with `Retry-After`, `state: busy`: [PieceStore.maxQueued] pieces are waiting. 400: bad numbers or no key. 405: not a GET.
 * - `GET /route/status` has [PieceStore.status] under `pieces`.
 *
 * Who may ask is who may ask for a route: the gate treats `/route/...` alike (open without users, any known token with them).
 * A build starts only for a square of a pack held here and the very key its tiles have, so nobody can make the server build
 * what its own pass would not, or more than once.
 */
object PieceRoutes {
    private val stores = ConcurrentHashMap<String, PieceStore>()

    /** The one store of [live]'s `out/`. */
    fun pieces(live: LiveTiles): PieceStore = stores.computeIfAbsent(live.outDir.absoluteFile.path) { PieceStore(live.outDir) }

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
            is PieceStore.Answer.None -> reply(
                ex, 404,
                mapOf("error" to if (a.have.isEmpty()) "no offline map here has map tiles in this square" else "not this one: the offline maps here have other tiles in this square", "state" to "none") +
                    square + mapOf("why" to if (a.have.isEmpty()) "outside" else "key", "have" to a.have),
            )
            is PieceStore.Answer.Failed -> reply(ex, 404, mapOf("error" to "the piece could not be built: ${a.error}", "state" to "failed") + square)
        }
    }

    private const val SIDE = 1 shl PartitionedGraphBuild.ZOOM

    /** Any later key's form too: a key this server cannot make is "not this one", not a bad request. */
    private val KEY = Regex("[0-9A-Za-z-]{1,64}")

    private fun reply(ex: HttpExchange, status: Int, body: Map<String, Any?>): Boolean =
        reply(ex, status, "application/json", (JsonWriter.write(body) + "\n").toByteArray())

    private fun reply(ex: HttpExchange, status: Int, type: String, bytes: ByteArray): Boolean {
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Access-Control-Allow-Origin", "*")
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
 *   phone fetched from here, so it waits for an ask), newest pack first. It runs after each graph pass of the catalog (start,
 *   refresh; so never with `buildGraphs` off) and after a `/build` job's `graph` phase. A pack it finished is marked with its archives' sizes and
 *   times, and a later start neither reads nor hashes its tiles.
 * - **On disk** a piece is written to a `.part` file, synced and renamed. A square has one file: a new one replaces the older key's.
 *   The pass deletes what no longer matches its pack, the `.part` files of a killed server and the folder of a pack that is gone.
 */
class PieceStore(
    val outDir: File,
    /** Asked pieces that may wait; a further one is told to come back. */
    val maxQueued: Int = 512,
    /** Runs around each build (tests hold or fail one there). */
    private val beforeBuild: (x: Int, y: Int) -> Unit = { _, _ -> },
    /** Runs before a finished piece gets its name (tests replace the pack or stop there). */
    private val beforeRename: (File) -> Unit = {},
) {
    sealed interface Answer {
        class Ready(val bytes: ByteArray) : Answer
        class Building(val ahead: Int, val retryAfterS: Int) : Answer
        class Busy(val queued: Int, val retryAfterS: Int) : Answer
        /** Not this one; [have]: the keys of the packs that have tiles there. */
        class None(val have: List<String>) : Answer
        class Failed(val error: String) : Answer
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

        private fun stamp() = listOf(vector, dem).joinToString("|") { f -> if (f == null) "-" else "${f.length()}:${f.lastModified()}" }
        fun changed() = stamp() != stamp

        private fun range(a: Double, b: Double) = Math.floor(a).toInt().coerceIn(0, SIDE - 1)..(Math.ceil(b).toInt() - 1).coerceIn(0, SIDE - 1)
        private val xs = range(WebMercator.lonToX(header.minLon, Z), WebMercator.lonToX(header.maxLon, Z))
        private val ys = range(WebMercator.latToY(header.maxLat, Z), WebMercator.latToY(header.minLat, Z))

        /** The squares its bounds touch, row by row. */
        fun squares(): Sequence<Pair<Int, Int>> = if (zoom < Z) emptySequence() else ys.asSequence().flatMap { y -> xs.asSequence().map { it to y } }
        fun touches(x: Int, y: Int) = zoom >= Z && x in xs && y in ys

        /** Whether every map tile of the square is the pack's own on `/osm`, not merged with the public one at the pack's edge (no tile read). */
        fun inside(x: Int, y: Int) = PieceKey.tiles(x, y, zoom).let { listOf(it.first(), it.last()) }.all { (tx, ty) -> map.complete(zoom, tx, ty) }

        fun key(x: Int, y: Int): String? = keys.computeIfAbsent(x to y) { lazy { read(x, y)?.key } }.value

        /** The square's tiles, or null when the pack has no map tile there. */
        fun read(x: Int, y: Int): Block? {
            val tiles = PieceKey.tiles(x, y, zoom)
            val held = LinkedHashMap<Long, ByteArray>()
            for ((tx, ty) in tiles) map.tile(zoom, tx, ty)?.let { held[TileIds.fromZxy(zoom, tx, ty)] = it }
            if (held.isEmpty()) return null
            // z13; where the square lacks one of those, z12 when it has all of them (heights for part of the roads read low).
            val deepest = minOf(heights?.reader?.header?.maxZoom ?: PieceKey.MAX_HEIGHT_ZOOM, PieceKey.MAX_HEIGHT_ZOOM)
            fun all(z: Int) = PieceKey.tiles(x, y, z).all { (tx, ty) -> heights!!.has(z, tx, ty) }
            val hz = if (heights == null || all(deepest)) deepest else (deepest - 1).takeIf { it >= MIN_HEIGHT_ZOOM && all(it) } ?: deepest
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
                    ?: runCatching { Pack(vector, dem) }.getOrNull()?.also { p -> if (marked(p)) for (f in files(p.dir)) p.keys[f.x to f.y] = lazyOf(f.key) }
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
        val there = packs().filter { it.touches(x, y) }
        // By its name: the key says what is in it, so this needs no tile read, and holds for a pack replaced since.
        for (p in there) load(p.dir, x, y, key)?.let { return Answer.Ready(it) }
        val have = LinkedHashSet<String>()
        for (p in there) {
            val k = runCatching { p.key(x, y) }.getOrNull() ?: continue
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

    /** Queues a pass over every pack ([PieceStore]); one asked for while another runs follows it. Never waits. */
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
            if (file.isFile) return true
            beforeBuild(x, y)
            val t0 = System.nanoTime()
            val b = block ?: p.read(x, y)
            if (b == null || b.key != key || p.changed()) return true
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
        yield { sweepGone() }
        for (p in packs().sortedByDescending { it.modified }) {
            filling = p.vector.name
            if (marked(p)) continue
            var failed = 0
            for ((x, y) in p.squares()) if (p.inside(x, y)) yield {
                // A replaced pack is left where it stands: its own pass follows its build, or the next refresh.
                try {
                    if (!p.changed()) p.read(x, y)?.takeIf { !p.changed() }?.let { b ->
                        p.keys[x to y] = lazyOf(b.key)
                        if (b.whole) { synchronized(lock) { current = b.key }; if (!make(p, x, y, b.key, b)) failed++ }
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
        parts(p.dir)
        val keep = files(p.dir).filter { f -> (f.key == p.key(f.x, f.y)).also { if (!it) f.file.delete() } }
        if (keep.isEmpty() || failed > 0 || p.changed()) return
        val part = Http.partFile(File(p.dir, MARK))
        part.writeText(mark(p, keep.size))
        Files.move(part.toPath(), File(p.dir, MARK).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Also the format's version, whose change is another key for every square, and how many files there were: a folder emptied by hand is built again. */
    private fun mark(p: Pack, files: Int) = "v${GraphTileFile.VERSION} ${p.stamp} $files\n"

    private fun marked(p: Pack): Boolean {
        val text = runCatching { File(p.dir, MARK).readText() }.getOrNull() ?: return false
        // More files than counted: pieces built on an ask since.
        return text.startsWith("v${GraphTileFile.VERSION} ${p.stamp} ") && files(p.dir).size >= (text.trim().substringAfterLast(' ').toIntOrNull() ?: return false)
    }

    /** The folders of packs that are gone. Only this class's own files are deleted, and a folder only when nothing else is in it. */
    private fun sweepGone() {
        for (dir in outDir.listFiles { f -> f.isDirectory && f.name.endsWith(DIR_SUFFIX) } ?: return) {
            if (File(outDir, dir.name.removeSuffix(DIR_SUFFIX) + ".pmtiles").isFile) continue
            parts(dir)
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

    /** For `/route/status`: `state` (`idle`, `building`), `pass` (the pack it is at), `queued`, `built` since start, timings, `asks` by answer, `failed`, and per pack its pieces. */
    fun status(): Map<String, Any?> {
        val (state, queued) = synchronized(lock) { (if (running) "building" else "idle") to queue.size }
        return linkedMapOf(
            "state" to state, "pass" to filling, "queued" to queued, "maxQueued" to maxQueued, "built" to built, "lastMs" to lastMs, "meanMs" to if (built == 0) null else Math.round(meanMs),
            "asks" to asks.mapValues { it.value.get() }.toSortedMap(), "failed" to failures.toSortedMap(),
            "packs" to packs().map { p ->
                val f = files(p.dir)
                linkedMapOf("vector" to p.vector.name, "dir" to p.dir.name, "pieces" to f.size, "bytes" to f.sumOf { it.file.length() }, "complete" to marked(p))
            },
        )
    }

    companion object {
        private const val Z = PartitionedGraphBuild.ZOOM
        private const val SIDE = 1 shl Z
        private const val MIN_HEIGHT_ZOOM = 12
        private const val MAX_RETRY_S = 60
        private const val DIR_SUFFIX = "-pieces"

        /** Written when a pack's pass ended with every piece in place. */
        const val MARK = "complete.txt"
        private val FILE = Regex("(\\d{1,4})-(\\d{1,4})-(p\\d{1,3}-[0-9a-f]{32})\\.idx")
        private val PART = Regex(".+\\.(\\d+)-\\d+\\.part")

        /** Where the pieces of [vector] lie: `rainier-outdoors-pieces/` beside `rainier-outdoors.pmtiles`. */
        fun dirOf(vector: File): File = File(vector.absoluteFile.parentFile, vector.name.removeSuffix(".pmtiles") + DIR_SUFFIX)
    }
}
