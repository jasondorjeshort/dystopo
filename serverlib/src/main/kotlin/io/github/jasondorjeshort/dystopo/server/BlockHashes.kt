package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpExchange
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

/**
 * T581 (ADR 0089 item 10): what the server's tiles are, by content, so a phone fetches only what changed. The routes, field by
 * field in `docs/SERVER.md` › What changed:
 * - `GET /blocks`: the layers with their zooms and data dates, and the limits.
 * - `POST /blocks` with `{"layer": "osm", "depth": 14, "blocks": ["11/327/715", ...]}`: one hash ([TileHash.block]) per block
 *   ([BlockKey]: a block's root, or a trunk tile), at most [MAX_BLOCKS].
 * - `GET /blocks/{layer}/{z}/{x}/{y}?depth=`: that block's tiles, one hash ([TileHash.of]) each.
 *
 * **Only what is held.** A tile is hashed as its route would serve it now, without fetching or rendering: a pack's, else the
 * kept copy of the public or the rendered tile. What is not kept, and a map tile the route merges at a pack's edge, is unknown,
 * and so is a block with one such tile. Asking does not count as a use of a kept tile (the caches' order stays).
 *
 * **Whose answer it is.** Each block's `version` names only what its own tiles come from: the packs that hold them
 * ([LiveTiles.Pack.identity]), the planet build where the public tile is served, [LiveTiles.CACHE_VERSION] where a rendered one
 * is. So a pack added elsewhere changes neither version nor hash here, unlike `/version`. One ask is answered from one list of
 * packs. A pack whose file was replaced or deleted under the server reads as unknown until [LiveTiles.addPack] opens the new
 * one, and a hash is kept only if its packs are still the files that were opened once the last tile was read, so no block is
 * half of the old and half of the new.
 *
 * **When it is worked out.** On the first ask, on a few low-priority threads; the ask waits at most [waitMs] and answers the rest
 * as pending, going on in the background, so no request thread is held (as `/build` answers 202 and `/catalog` hashes behind).
 *
 * **What is kept.** A block's hash, not its tiles': [RECORD] bytes on disk and about 100 in memory. On disk under `hashes/` in the
 * tile cache, a file per version, so it survives a restart and is used again when a pack comes back; the least recently used
 * files go past [CAP_MB]. In memory whole files, the least recently used dropped past [MAX_KEPT]. A hash outlives a public tile the
 * cache has dropped, since one build's tile never changes; a rendered one may, so a block with one is kept in memory only and
 * forgotten when a tile of it is rendered again ([rendered]).
 */
class BlockHashes(
    private val live: LiveTiles,
    dir: File,
    private val waitMs: Long = WAIT_MS,
    workers: Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
) {
    /** One block to one depth, in a Long: the zoom, the depth and the tile, which is under 2^13 each way. */
    private fun unit(k: BlockKey, depth: Int): Long = (((depth.toLong() shl 5) or k.z.toLong()) shl 28) or (k.x.toLong() shl 14) or k.y.toLong()

    /** Where the route takes one tile from. */
    private sealed interface From {
        class Of(val pack: LiveTiles.Pack) : From
        data object Public : From
        data object Rendered : From

        /** The public tile with what [packs] have of it, merged by `/osm`. */
        class Edge(val packs: List<LiveTiles.Pack>) : From

        /** The route has none at this zoom. */
        data object Nowhere : From
    }

    /**
     * What a block's tiles come from: its [version] (null: the planet build is not known, or nothing serves it) and [dataMs], the
     * [packs] used; [never] when one of its tiles can never be hashed, [rendered] when one is a rendered tile.
     */
    private class Ground(val version: String?, val dataMs: Long?, val packs: List<LiveTiles.Pack>, val never: Boolean, val rendered: Boolean)

    /** One layer as it was at an ask: its packs in order and the planet build. Another list of packs is another state. */
    private inner class State(val layer: BlockLayer, val packs: List<LiveTiles.Pack>, val build: String?) {
        private val grounds = ConcurrentHashMap<Long, Ground>()
        private val same = ConcurrentHashMap<String, Ground>()

        /** For a block found unknown, the first file it lacked: the next ask looks for that one alone. */
        val missing = ConcurrentHashMap<Long, File>()

        /** Blocks a pack could not give a tile of (a damaged archive); not tried again until the packs change. */
        val broken: MutableSet<Long> = ConcurrentHashMap.newKeySet()

        /** The packs that reach [k]; a tile of it can come from no other. */
        fun near(k: BlockKey) = packs.filter { it.touches(k.z, k.x, k.y) }

        /** As [LiveTiles.osm] and [LiveTiles.demAsync] choose; `BlockHashesTest` holds the two against each other. */
        fun from(near: List<LiveTiles.Pack>, z: Int, x: Int, y: Int): From = when (layer) {
            BlockLayer.MAP -> near.firstOrNull { it.complete(z, x, y) && it.has(z, x, y) }?.let { From.Of(it) }
                ?: near.filter { it.has(z, x, y) }.let { if (it.isEmpty()) From.Public else From.Edge(it) }
            BlockLayer.ELEVATION -> near.firstOrNull { it.has(z, x, y) }?.let { From.Of(it) }
                ?: if (z in LiveTiles.LIVE_MIN_ZOOM..LiveTiles.LIVE_MAX_ZOOM) From.Rendered else From.Nowhere
        }

        /** The kept copy of a tile no pack gives; null when the planet build is not known. */
        fun kept(from: From, t: TileId): File? = if (from == From.Rendered) live.demFile(t) else build?.let { live.ofmFile(it, t) }

        fun ground(k: BlockKey, depth: Int): Ground = grounds[unit(k, depth)] ?: find(k, depth).also {
            if (grounds.size >= MAX_KEPT) grounds.clear()
            grounds[unit(k, depth)] = it
        }

        private fun find(k: BlockKey, depth: Int): Ground {
            val near = near(k)
            val used = LinkedHashSet<LiveTiles.Pack>()
            var public = false; var rendered = false; var never = false
            BlockTiles.forEach(k, depth) { z, x, y ->
                when (val f = from(near, z, x, y)) {
                    is From.Of -> used += f.pack
                    is From.Edge -> { used += f.packs; public = true; never = true }
                    From.Public -> public = true
                    From.Rendered -> rendered = true
                    From.Nowhere -> never = true
                }
            }
            val inOrder = near.filter { it in used }
            val parts = listOfNotNull(
                build.takeIf { public }, LiveTiles.CACHE_VERSION.takeIf { rendered },
                inOrder.takeIf { it.isNotEmpty() }?.let { list -> LiveTiles.sha256(list.joinToString("|") { it.identity }.toByteArray()).take(16) },
            )
            val version = parts.joinToString(".").takeIf { it.isNotEmpty() && !(public && build == null) }
            val dates = inOrder.map { it.dataMs } + build?.takeIf { public }?.let(LiveTiles::buildDateMs)
            val g = Ground(version, dates.filterNotNull().maxOrNull(), inOrder, never || version == null, rendered)
            return if (g.never) g else same.getOrPut(version!!) { g } // one object for all the blocks of one pack
        }
    }

    /** The hashes known of one version, as its file holds them. */
    private class Store(val file: File, val hashes: HashMap<Long, ByteArray>)

    private val cache = BoundedCache("hashes", dir, CAP_MB * LiveTiles.MB)
    private val home = File(dir, "h${TileHash.VERSION}-$RULE")
    private val states = HashMap<BlockLayer, State>()
    private val stores = LinkedHashMap<String, Store>(16, 0.75f, true)

    // Blocks with a rendered tile: (version, hash), by block; [reading] holds a mark while one is worked out.
    private val drawn = HashMap<Long, Pair<String, ByteArray>>()
    private val reading = HashMap<Long, Any>()

    private val queue = LinkedBlockingQueue<Runnable>()
    private val pool = ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS, queue) { r ->
        Thread(r, "block-hashes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val running = ConcurrentHashMap<Pair<State, Long>, CompletableFuture<Hashed?>>()

    /** Asks waiting for the workers at once; one more is answered with what is known. */
    private val waiting = Semaphore(MAX_WAITING)

    private val asks = AtomicLong()
    private val worked = AtomicLong()
    private val tilesHashed = AtomicLong()

    /** A block's answer: its hash, or null for unknown. */
    private class Hashed(val hash: ByteArray?)

    private fun state(layer: BlockLayer): State {
        val packs = live.packs(layer)
        val build = if (layer == BlockLayer.MAP) live.heldBuild() else null
        return synchronized(states) {
            states[layer]?.takeIf { it.packs == packs && it.build == build } ?: State(layer, packs, build).also { states[layer] = it }
        }
    }

    // ---- what is kept ----

    private fun kept(layer: BlockLayer, g: Ground, unit: Long): ByteArray? =
        if (g.rendered) synchronized(drawn) { drawn[unit]?.takeIf { it.first == g.version }?.second }
        else synchronized(stores) { store(layer, g.version!!).hashes[unit] }

    private fun keep(layer: BlockLayer, g: Ground, unit: Long, hash: ByteArray) = synchronized(stores) {
        val s = store(layer, g.version!!)
        if (s.hashes.put(unit, hash) != null) return@synchronized
        try {
            s.file.parentFile.mkdirs()
            FileOutputStream(s.file, true).use { it.write(record(unit, hash)) } // one write, so another server's record is not cut into
            cache.added(s.file)
        } catch (_: java.io.IOException) {
            // A full disk: known until the restart.
        }
    }

    /** The hashes of [version], read from its file the first time; call it under [stores]. */
    private fun store(layer: BlockLayer, version: String): Store {
        val name = "${layer.route}-$version.bin"
        stores[name]?.let { return it }
        val s = Store(File(home, name), HashMap())
        val bytes = try { if (s.file.isFile) s.file.readBytes() else ByteArray(0) } catch (_: java.io.IOException) { ByteArray(0) }
        var at = 0
        while (at + RECORD <= bytes.size) {
            val b = ByteBuffer.wrap(bytes, at, RECORD)
            val unit = b.getLong()
            val hash = ByteArray(TileHash.BYTES).also { b.get(it) }
            if (b.getInt() != crc(bytes, at)) break
            s.hashes[unit] = hash
            at += RECORD
        }
        if (at < bytes.size) runCatching { // cut short by a kill: what follows is worked out again
            val part = Http.partFile(s.file).also { it.writeBytes(bytes.copyOf(at)) }
            Files.move(part.toPath(), s.file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (at > 0) cache.touch(s.file)
        stores[name] = s
        val oldest = stores.values.iterator()
        var total = stores.values.sumOf { it.hashes.size }
        while (total > MAX_KEPT && stores.size > 1) { total -= oldest.next().hashes.size; oldest.remove() }
        return s
    }

    private fun record(unit: Long, hash: ByteArray): ByteArray {
        val r = ByteArray(RECORD)
        val b = ByteBuffer.wrap(r).putLong(unit).put(hash)
        b.putInt(crc(r, 0))
        return r
    }

    private fun crc(b: ByteArray, at: Int): Int = CRC32().also { it.update(b, at, RECORD - 4) }.value.toInt()

    /** Elevation tile [t] was rendered (again): what was known of its block is forgotten, and what is being read now is not kept. */
    internal fun rendered(t: TileId) {
        val k = BlockKey.of(BlockLayer.ELEVATION, t.z, t.x, t.y) ?: return
        synchronized(drawn) { for (d in k.z..k.deepest) { drawn.remove(unit(k, d)); reading.remove(unit(k, d)) } }
    }

    // ---- working one out ----

    /** The hashes of [k]'s tiles by index: [NONE] for one the source has none of, null for unknown. [stopEarly]: null for the whole when one is. */
    private fun tiles(s: State, k: BlockKey, depth: Int, stopEarly: Boolean): List<ByteArray?>? {
        val near = s.near(k)
        val from = ArrayList<Pair<TileId, From>>()
        BlockTiles.forEach(k, depth) { z, x, y -> from += TileId(z, x, y) to s.from(near, z, x, y) }
        // Looked for before anything is read: most blocks of a cache lack a tile somewhere.
        if (stopEarly) for ((t, f) in from) if (f == From.Public || f == From.Rendered) {
            val file = s.kept(f, t) ?: return null
            if (!file.isFile) { s.missing[unit(k, depth)] = file; return null }
        }
        return from.map { (t, f) ->
            val bytes = when (f) {
                is From.Of -> f.pack.tile(t.z, t.x, t.y)
                From.Public, From.Rendered -> try { s.kept(f, t)?.takeIf { it.isFile }?.readBytes() } catch (_: java.io.IOException) { null } // evicted
                    ?.let { if (f == From.Public && t.z < LiveTiles.GLACIER_MIN_ZOOM) LiveTiles.withoutGlaciers(it).first else it }
                is From.Edge, From.Nowhere -> null
            }
            if (bytes == null && stopEarly) return null
            bytes?.let { if (it.isEmpty()) NONE else TileHash.of(s.layer, it).also { tilesHashed.incrementAndGet() } }
        }
    }

    /** Reads and hashes [k]; the tiles by index, or null when they are not all known (with [stopEarly]) or changed meanwhile. */
    private fun work(s: State, g: Ground, k: BlockKey, depth: Int, stopEarly: Boolean): List<ByteArray?>? {
        val unit = unit(k, depth)
        val mark = Any()
        if (g.rendered) synchronized(drawn) { reading[unit] = mark }
        val tiles = tiles(s, k, depth, stopEarly)
        val whole = tiles != null && tiles.none { it == null }
        if (g.packs.any { !it.unchanged() }) return null
        if (g.rendered) synchronized(drawn) {
            if (!reading.remove(unit, mark)) return if (stopEarly) null else tiles
            if (whole) {
                if (drawn.size >= MAX_KEPT) drawn.clear()
                drawn[unit] = g.version!! to hashOf(tiles!!)
            }
        } else if (whole && !g.never) keep(s.layer, g, unit, hashOf(tiles!!))
        if (whole) worked.incrementAndGet()
        return tiles
    }

    private fun hashOf(tiles: List<ByteArray?>) = TileHash.block(tiles.map { h -> h.takeIf { it !== NONE } })

    /** Queues [k], once however many ask; null when the queue is full. The result is null when it must be asked again. */
    private fun submit(s: State, g: Ground, k: BlockKey, depth: Int): CompletableFuture<Hashed?>? {
        val id = s to unit(k, depth)
        running[id]?.let { return it }
        if (queue.size >= MAX_QUEUED) return null
        val mine = CompletableFuture<Hashed?>()
        running.putIfAbsent(id, mine)?.let { return it }
        pool.execute {
            val r = try {
                s.missing.remove(id.second)
                val tiles = work(s, g, k, depth, stopEarly = true)
                when {
                    tiles != null -> Hashed(hashOf(tiles))
                    s.missing.containsKey(id.second) -> Hashed(null)
                    else -> null
                }
            } catch (e: Throwable) {
                if (g.packs.all { it.unchanged() }) s.broken += id.second
                Hashed(null)
            }
            running.remove(id, mine)
            mine.complete(r)
        }
        return mine
    }

    /** What can be said of [k] at once; null when its tiles must be read. */
    private fun known(s: State, g: Ground, k: BlockKey, depth: Int, gone: Set<LiveTiles.Pack>): Hashed? {
        val unit = unit(k, depth)
        if (g.never || g.packs.any { it in gone } || unit in s.broken) return Hashed(null)
        kept(s.layer, g, unit)?.let { return Hashed(it) }
        val lacked = s.missing[unit] ?: s.from(s.near(k), k.z, k.x, k.y).let { f -> if (f is From.Of) null else s.kept(f, TileId(k.z, k.x, k.y)) }
        return if (lacked != null && !lacked.isFile) Hashed(null) else null
    }

    // ---- the answers ----

    /** `POST /blocks`: [blocks] of [layer], each to [depth] (a trunk tile is one tile whatever it is), grouped by what they come from. */
    fun listing(layer: BlockLayer, depth: Int, blocks: Collection<BlockKey>): Map<String, Any?> {
        asks.incrementAndGet()
        val s = state(layer)
        val gone = s.packs.filterNot { it.unchanged() }.toSet()
        val answers = LinkedHashMap<BlockKey, Pair<Ground, Hashed?>>()
        val asked = LinkedHashMap<BlockKey, CompletableFuture<Hashed?>>()
        for (k in blocks) {
            val d = minOf(depth, k.deepest)
            val g = groundOf(s, k, d)
            answers[k] = g to known(s, g, k, d, gone)
        }
        for ((k, a) in answers) if (a.second == null) submit(s, a.first, k, minOf(depth, k.deepest))?.let { asked[k] = it }
        if (asked.isNotEmpty() && waiting.tryAcquire()) try {
            val until = System.nanoTime() + waitMs * 1_000_000
            for (f in asked.values) f.get(maxOf(0L, until - System.nanoTime()), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            // The rest is pending.
        } finally {
            waiting.release()
        }
        for ((k, f) in asked) if (f.isDone) answers[k] = answers.getValue(k).first to f.join()
        val pending = answers.values.any { it.second == null }
        return linkedMapOf<String, Any?>(
            "layer" to layer.route, "depth" to depth,
            "groups" to answers.entries.groupBy { it.value.first.version to it.value.first.dataMs }.map { (v, list) ->
                linkedMapOf(
                    "version" to v.first, "dataMs" to v.second,
                    "hashes" to list.mapNotNull { (k, a) -> a.second?.hash?.let { name(k) to hex(it) } }.toMap(LinkedHashMap()),
                    "unknown" to list.filter { (_, a) -> a.second?.let { it.hash == null } == true }.map { name(it.key) },
                    "pending" to list.filter { (_, a) -> a.second == null }.map { name(it.key) },
                )
            },
        ).also { if (pending) it["retryAfterS"] = RETRY_AFTER_S }
    }

    /** `GET /blocks/{layer}/{z}/{x}/{y}`: [k]'s tiles to [depth], read now; what is not held is unknown tile by tile. */
    fun block(k: BlockKey, depth: Int): Map<String, Any?> {
        val s = state(k.layer)
        val g = groundOf(s, k, depth)
        val tiles = if (g.packs.all { it.unchanged() }) runCatching { work(s, g, k, depth, stopEarly = false) }.getOrNull() else null
        val hashes = LinkedHashMap<String, Any?>()
        val none = ArrayList<String>(); val unknown = ArrayList<String>()
        BlockTiles.forEach(k, depth) { z, x, y ->
            val h = tiles?.get(BlockTiles.index(k, z, x, y))
            when {
                h == null -> unknown += "$z/$x/$y"
                h === NONE -> none += "$z/$x/$y"
                else -> hashes["$z/$x/$y"] = hex(h)
            }
        }
        return linkedMapOf(
            "layer" to k.layer.route, "block" to name(k), "depth" to depth, "version" to g.version, "dataMs" to g.dataMs,
            "hash" to if (tiles != null && unknown.isEmpty()) hex(hashOf(tiles)) else null,
            "tiles" to hashes, "none" to none, "unknown" to unknown,
        )
    }

    /** A pack replaced or deleted under the server may fail to say what it has: nothing is known of the ground then. */
    private fun groundOf(s: State, k: BlockKey, depth: Int): Ground =
        runCatching { s.ground(k, depth) }.getOrElse { Ground(null, null, emptyList(), never = true, rendered = false) }

    /** `GET /blocks`. */
    fun help(): Map<String, Any?> = linkedMapOf(
        "post" to "POST /blocks with {\"layer\": \"osm\", \"depth\": 14, \"blocks\": [\"11/327/715\"]}: one hash per block; GET /blocks/osm/11/327/715?depth=14: its tiles' (docs/SERVER.md, What changed)",
        "layers" to BlockLayer.entries.associate { l -> l.route to linkedMapOf("root" to l.root, "deepest" to l.deepest, "dataMs" to live.dataMs(l)) },
        "maxBlocks" to MAX_BLOCKS,
        "hashVersion" to TileHash.VERSION,
    )

    /** `/stats` `blockHashes`. */
    fun json(): Map<String, Any?> = linkedMapOf(
        "asks" to asks.get(), "blocksHashed" to worked.get(), "tilesHashed" to tilesHashed.get(), "queued" to queue.size, "running" to pool.activeCount,
        "inMemory" to synchronized(stores) { stores.values.sumOf { it.hashes.size } } + synchronized(drawn) { drawn.size },
        "disk" to cache.json(),
    )

    private fun name(k: BlockKey) = "${k.z}/${k.x}/${k.y}"
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    // ---- HTTP ----

    private class Refused(val status: Int, message: String) : Exception(message)

    /** Answers `/blocks` and what is under it, JSON always. */
    fun handle(ex: HttpExchange, path: String) {
        val (status, body) = try {
            200 to when {
                path != ROUTE -> if (ex.requestMethod == "GET") block(path, ex.requestURI.rawQuery) else throw Refused(405, "GET a block's tiles")
                ex.requestMethod == "GET" -> help()
                ex.requestMethod == "POST" -> {
                    val body = ex.requestBody.use { it.readNBytes(MAX_BODY + 1) }
                    if (body.size > MAX_BODY) throw Refused(413, "the body is over ${MAX_BODY / 1024} KiB; ask for at most $MAX_BLOCKS blocks at a time")
                    listing(body.decodeToString())
                }
                else -> throw Refused(405, "POST /blocks with a JSON body; GET /blocks for the layers and limits")
            }
        } catch (e: Refused) {
            e.status to linkedMapOf<String, Any?>("error" to e.message, "status" to e.status)
        }
        val bytes = JsonWriter.write(body).toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.responseHeaders.add("Access-Control-Allow-Origin", "*")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun listing(text: String): Map<String, Any?> {
        val doc = try { MiniJson.parseObject(text) } catch (e: Exception) { throw Refused(400, "the body is not a JSON object") }
        val layer = layer(doc["layer"] as? String)
        val depth = depth(layer, doc["depth"]?.let { (it as? Number)?.toInt() ?: throw Refused(400, "depth must be a number") })
        val names = doc["blocks"] as? List<*> ?: throw Refused(400, "blocks must be a list of \"z/x/y\"")
        if (names.size > MAX_BLOCKS) throw Refused(413, "${names.size} blocks; ask for at most $MAX_BLOCKS at a time")
        return listing(layer, depth, names.mapTo(LinkedHashSet()) { key(layer, it as? String ?: throw Refused(400, "blocks must be a list of \"z/x/y\"")) })
    }

    private fun block(path: String, rawQuery: String?): Map<String, Any?> {
        val parts = path.removePrefix("$ROUTE/").split('/', limit = 2)
        val layer = layer(parts[0])
        val k = key(layer, parts.getOrElse(1) { "" })
        val asked = rawQuery?.split('&')?.firstOrNull { it.startsWith("depth=") }?.substringAfter('=')?.let { it.toIntOrNull() ?: throw Refused(400, "depth must be a number") }
        return block(k, minOf(depth(layer, asked), k.deepest))
    }

    private fun layer(name: String?) = BlockLayer.entries.firstOrNull { it.route == name }
        ?: throw Refused(400, "layer must be ${BlockLayer.entries.joinToString(" or ") { it.route }}")

    private fun depth(l: BlockLayer, asked: Int?): Int = (asked ?: l.deepest).also { if (it !in l.root..l.deepest) throw Refused(400, "depth must be ${l.root} to ${l.deepest} for ${l.route}") }

    private fun key(layer: BlockLayer, name: String): BlockKey {
        val n = NAME.matchEntire(name)?.destructured?.toList()?.map { it.toInt() }
        return n?.let { (z, x, y) -> runCatching { BlockKey(layer, z, x, y) }.getOrNull() }
            ?: throw Refused(400, "'${name.take(40)}' is not a block of ${layer.route}: z/x/y with z 0 to ${layer.root}")
    }

    companion object {
        const val ROUTE = "/blocks"

        /** The most blocks in one ask: a state's map is 1,314, its elevation 16 times that in six asks. */
        const val MAX_BLOCKS = 4096
        private const val MAX_BODY = 128 * 1024

        /** How long an ask waits for what is not known yet; a small ask is answered whole, a large one mostly pending. */
        const val WAIT_MS = 2_000L
        const val RETRY_AFTER_S = 5
        private const val MAX_WAITING = 4
        private const val MAX_QUEUED = 4 * MAX_BLOCKS

        /** Raise it when the tile routes serve something else for the same packs and build (as [LiveTiles.withoutGlaciers] did). */
        private const val RULE = 1

        /** The block, its hash and a CRC-32. */
        private const val RECORD = 8 + TileHash.BYTES + 4
        const val CAP_MB = 64L
        private const val MAX_KEPT = 400_000

        private val NONE = ByteArray(0)
        private val NAME = Regex("(\\d{1,2})/(\\d{1,5})/(\\d{1,5})")
    }
}
