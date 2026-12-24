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
 * What a request thread does itself, looking a listing's blocks up in the packs' directories and reading one block's tiles, is
 * done by [MAX_WORKING] requests at once. T598: up to [MAX_IN_LINE] more wait [BUSY_WAIT_MS] for a place, in the order they came;
 * what comes on top, or waited in vain, is a 429, so the other threads stay free for tiles.
 *
 * **What is kept.** A block's hash, not its tiles': [RECORD] bytes on disk and about 100 in memory. On disk under `hashes/` in the
 * tile cache, a file per version and [REGION] by [REGION] tiles, so it survives a restart and is used again when a pack comes back;
 * the least recently used files go past [CAP_MB]. In memory whole files, a few hundred KB at most each, the least recently used
 * dropped past [MAX_KEPT] hashes or [MAX_STORES] files. A hash outlives a public tile the
 * cache has dropped, since one build's tile never changes; a rendered one may, so a block with one is kept in memory only and
 * forgotten when a tile of it is rendered again ([rendered]).
 */
class BlockHashes(
    private val live: LiveTiles,
    dir: File,
    private val waitMs: Long = WAIT_MS,
    private val retryMs: Long = RETRY_BROKEN_MS,
    private val busyWaitMs: Long = BUSY_WAIT_MS,
    workers: Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
) {
    /** One block to one depth, in a Long: the zoom, the depth and the tile, which is under 2^13 each way. */
    private fun unit(k: BlockKey, depth: Int): Long = (((depth.toLong() shl 5) or k.z.toLong()) shl 28) or (k.x.toLong() shl 14) or k.y.toLong()

    /** A map of the [max] entries used last; one that comes in puts out only the one unused longest. */
    private class Recent<K, V>(private val max: Int) {
        private val map = object : LinkedHashMap<K, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }

        @Synchronized operator fun get(k: K): V? = map[k]
        @Synchronized operator fun set(k: K, v: V) { map[k] = v }
        @Synchronized fun remove(k: K) { map.remove(k) }
    }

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
    private data class Ground(val version: String?, val dataMs: Long?, val packs: List<LiveTiles.Pack>, val never: Boolean, val rendered: Boolean)

    /** One layer as it was at an ask: its packs in order and the planet build. Another list of packs is another state. */
    private inner class State(val layer: BlockLayer, val packs: List<LiveTiles.Pack>, val build: String?) {
        /** Only of blocks a pack reaches: the rest is found without a lookup, so an ask for the whole world keeps nothing. */
        private val grounds = Recent<Long, Ground>(MAX_GROUNDS)
        private val same = Recent<Ground, Ground>(MAX_SAME)

        /** For a block found unknown, the first file it lacked: the next ask looks for that one alone. */
        val missing = Recent<Long, File>(MAX_FAILED)

        /** Blocks with a tile that is there and could not be read (a damaged archive, a file another program holds), and when ([System.nanoTime]). */
        val broken = Recent<Long, Long>(MAX_FAILED)

        fun isBroken(unit: Long) = broken[unit]?.let { System.nanoTime() - it < retryMs * 1_000_000 } ?: false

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

        fun ground(k: BlockKey, depth: Int): Ground = grounds[unit(k, depth)] ?: near(k).let { near ->
            find(k, depth, near).also { if (near.isNotEmpty()) grounds[unit(k, depth)] = it }
        }

        private fun find(k: BlockKey, depth: Int, near: List<LiveTiles.Pack>): Ground {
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
            return same[g] ?: g.also { same[it] = it } // one object for all the blocks of one pack
        }
    }

    /** The hashes known of one version and region, as its file holds them: at most a hash per block and depth, 16,384. */
    private class Store(val file: File, val hashes: HashMap<Long, ByteArray>)

    private val cache = BoundedCache("hashes", dir, CAP_MB * LiveTiles.MB)
    private val home = File(dir, "h${TileHash.VERSION}-$RULE")
    private val states = HashMap<BlockLayer, State>()
    private val stores = LinkedHashMap<String, Store>(16, 0.75f, true)

    /** The hashes in [stores]. */
    private var stored = 0

    // Blocks with a rendered tile: (version, hash), by block; [reading] holds a mark while one is worked out.
    private val drawn = object : LinkedHashMap<Long, Pair<String, ByteArray>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Pair<String, ByteArray>>?) = size > MAX_DRAWN
    }
    private val reading = HashMap<Long, Any>()

    private val queue = LinkedBlockingQueue<Runnable>()
    private val pool = ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS, queue) { r ->
        Thread(r, "block-hashes").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val running = ConcurrentHashMap<Pair<State, Long>, CompletableFuture<Hashed?>>()

    /** Asks waiting for the workers at once; one more is answered with what is known. */
    private val waiting = Semaphore(MAX_WAITING)

    /** Requests looking up or reading on their own thread; fair, so that asking without pause does not pass those in line. */
    internal val working = Semaphore(MAX_WORKING, true)

    /** Requests waiting for a place in [working]. */
    internal val inLine = Semaphore(MAX_IN_LINE)

    /**
     * A place in [working], waited for in line. `/blocks` holds 14 request threads at most: [MAX_WORKING] at work, [MAX_IN_LINE] in
     * line, and [MAX_WAITING] listings that have left their place and wait [waitMs] for the workers.
     */
    private fun place(): Boolean {
        // The timed form keeps to the line; the plain one would pass it.
        if (working.tryAcquire(0, TimeUnit.MILLISECONDS)) return true
        if (!inLine.tryAcquire()) return false
        try { return working.tryAcquire(busyWaitMs, TimeUnit.MILLISECONDS) } finally { inLine.release() }
    }

    private inline fun <T> working(f: () -> T): T {
        if (!place()) throw Refused(429, "the server is busy with other asks for blocks; ask again", BUSY_RETRY_S)
        try { return f() } finally { working.release() }
    }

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
        else synchronized(stores) { store(layer, g.version!!, unit).hashes[unit] }

    private fun keep(layer: BlockLayer, g: Ground, unit: Long, hash: ByteArray) = synchronized(stores) {
        val s = store(layer, g.version!!, unit)
        if (s.hashes.put(unit, hash) != null) return@synchronized
        stored++
        trim()
        try {
            s.file.parentFile.mkdirs()
            FileOutputStream(s.file, true).use { it.write(record(unit, hash)) } // one write, so another server's record is not cut into
            cache.added(s.file)
        } catch (_: java.io.IOException) {
            // A full disk: known until the restart.
        }
    }

    /** The hashes of [version] around [unit], read from their file the first time; call it under [stores]. */
    private fun store(layer: BlockLayer, version: String, unit: Long): Store {
        val z = (unit shr 28).toInt() and 31
        val x = (unit shr 14).toInt() and 0x3FFF
        val y = unit.toInt() and 0x3FFF
        val name = "${layer.route}-$version-$z-${x / REGION}-${y / REGION}.bin"
        stores[name]?.let { return it }
        val s = Store(File(home, name), HashMap())
        val bytes = try { if (s.file.isFile) s.file.readBytes() else ByteArray(0) } catch (_: java.io.IOException) { ByteArray(0) }
        var at = 0
        while (at + RECORD <= bytes.size) {
            val b = ByteBuffer.wrap(bytes, at, RECORD)
            val u = b.getLong()
            val hash = ByteArray(TileHash.BYTES).also { b.get(it) }
            if (b.getInt() != crc(bytes, at)) break
            s.hashes[u] = hash
            at += RECORD
        }
        // Cut short by a kill (what follows is worked out again), or with records twice from two servers on one cache.
        if (bytes.size != s.hashes.size * RECORD) runCatching {
            val part = Http.partFile(s.file).also { p -> p.outputStream().buffered().use { o -> for ((u, h) in s.hashes) o.write(record(u, h)) } }
            Files.move(part.toPath(), s.file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (at > 0) cache.touch(s.file)
        stores[name] = s
        stored += s.hashes.size
        trim()
        return s
    }

    /** The store used last stays, and holds far less than [MAX_KEPT]. */
    private fun trim() {
        val oldest = stores.values.iterator()
        while ((stored > MAX_KEPT || stores.size > MAX_STORES) && stores.size > 1) { stored -= oldest.next().hashes.size; oldest.remove() }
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

    /**
     * The hashes of [k]'s tiles by index: [NONE] for one the source has none of, null for unknown. With [stopEarly] null for the
     * whole when a tile is not there, the file noted in [State.missing], and a throw when one is there and cannot be read.
     */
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
            val bytes = try {
                when (f) {
                    is From.Of -> f.pack.tile(t.z, t.x, t.y)
                    From.Public, From.Rendered -> s.kept(f, t)?.let { file ->
                        try { file.readBytes() } catch (e: java.io.IOException) {
                            if (file.isFile) throw e
                            if (stopEarly) s.missing[unit(k, depth)] = file // evicted since it was looked for
                            null
                        }
                    }?.let { if (f == From.Public && t.z < LiveTiles.GLACIER_MIN_ZOOM) LiveTiles.withoutGlaciers(it).first else it }
                    is From.Edge, From.Nowhere -> null
                }
            } catch (e: Exception) {
                if (stopEarly) throw e
                null
            }
            if (bytes == null && stopEarly) return null
            bytes?.let { if (it.isEmpty()) NONE else TileHash.of(s.layer, it).also { tilesHashed.incrementAndGet() } }
        }
    }

    /**
     * Reads and hashes [k]; the tiles by index, or null when they are not all known (with [stopEarly]) or changed meanwhile. [job] is
     * the caller's own entry in [running], when it has one.
     */
    private fun work(s: State, g: Ground, k: BlockKey, depth: Int, stopEarly: Boolean, job: CompletableFuture<Hashed?>? = null): List<ByteArray?>? {
        val unit = unit(k, depth)
        val mark = Any()
        if (g.rendered) synchronized(drawn) { reading[unit] = mark }
        val tiles = try { tiles(s, k, depth, stopEarly) } catch (e: Throwable) {
            if (g.rendered) synchronized(drawn) { reading.remove(unit, mark) }
            throw e
        }
        val whole = tiles != null && tiles.none { it == null }
        if (g.packs.any { !it.unchanged() }) return null
        if (g.rendered) synchronized(drawn) {
            if (!reading.remove(unit, mark)) return if (stopEarly) null else tiles
            if (whole) {
                drawn[unit] = g.version!! to hashOf(tiles!!)
                // T599: what is known answers from here; the job, still in the map, would hand this hash to an ask after the next [rendered].
                if (job != null) running.remove(s to unit, job)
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
                val tiles = work(s, g, k, depth, stopEarly = true, job = mine)
                when {
                    tiles != null -> Hashed(hashOf(tiles))
                    s.missing[id.second] != null -> Hashed(null)
                    else -> null
                }
            } catch (e: Throwable) {
                if (g.packs.all { it.unchanged() }) s.broken[id.second] = System.nanoTime()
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
        if (g.never || g.packs.any { it in gone } || s.isBroken(unit)) return Hashed(null)
        kept(s.layer, g, unit)?.let { return Hashed(it) }
        val lacked = s.missing[unit] ?: s.from(s.near(k), k.z, k.x, k.y).let { f -> if (f is From.Of) null else s.kept(f, TileId(k.z, k.x, k.y)) }
        return if (lacked != null && !lacked.isFile) Hashed(null) else null
    }

    // ---- the answers ----

    /**
     * `POST /blocks`: [blocks] of [layer], each to [depth], grouped by what they come from. Here and in [block] the answer repeats the
     * depth asked, for a trunk tile too, which is one tile whatever it is.
     */
    fun listing(layer: BlockLayer, depth: Int, blocks: Collection<BlockKey>): Map<String, Any?> {
        asks.incrementAndGet()
        val s = state(layer)
        val gone = s.packs.filterNot { it.unchanged() }.toSet()
        val answers = LinkedHashMap<BlockKey, Pair<Ground, Hashed?>>()
        val asked = LinkedHashMap<BlockKey, CompletableFuture<Hashed?>>()
        working {
            for (k in blocks) {
                val d = minOf(depth, k.deepest)
                val g = groundOf(s, k, d)
                answers[k] = g to known(s, g, k, d, gone)
            }
            for ((k, a) in answers) if (a.second == null) submit(s, a.first, k, minOf(depth, k.deepest))?.let { asked[k] = it }
        }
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

    /** `GET /blocks/{layer}/{z}/{x}/{y}`: [k]'s tiles to the depth [asked], read now; what is not held is unknown tile by tile. */
    fun block(k: BlockKey, asked: Int): Map<String, Any?> = working {
        val depth = minOf(asked, k.deepest)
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
        linkedMapOf(
            "layer" to k.layer.route, "block" to name(k), "depth" to asked, "version" to g.version, "dataMs" to g.dataMs,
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
        "inMemory" to synchronized(stores) { stored } + synchronized(drawn) { drawn.size },
        "disk" to cache.json(),
    )

    private fun name(k: BlockKey) = "${k.z}/${k.x}/${k.y}"
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    // ---- HTTP ----

    private class Refused(val status: Int, message: String, val retryAfterS: Int? = null) : Exception(message)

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
            e.retryAfterS?.let { ex.responseHeaders.add("Retry-After", "$it") }
            e.status to linkedMapOf<String, Any?>("error" to e.message, "status" to e.status)
        } catch (e: RuntimeException) { // a fault of ours, never the client's
            live.errors.incrementAndGet()
            500 to linkedMapOf<String, Any?>("error" to e.toString(), "status" to 500)
        }
        val bytes = JsonWriter.write(body).toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.responseHeaders.add("Access-Control-Allow-Origin", "*")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun listing(text: String): Map<String, Any?> {
        val doc = try { MiniJson.parseObject(text) } catch (e: Exception) { throw Refused(400, "the body is not a JSON object") }
            catch (e: StackOverflowError) { throw Refused(400, "the body is nested too deep") }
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
        return block(k, depth(layer, asked))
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
        const val MAX_WORKING = 4

        /** See [place]: with the others 14 of the 32 threads a server has by default. */
        const val MAX_IN_LINE = 6
        const val BUSY_WAIT_MS = 500L
        const val BUSY_RETRY_S = 2
        private const val MAX_QUEUED = 4 * MAX_BLOCKS

        /** A block whose tile is there and cannot be read is unknown this long, then tried again. */
        const val RETRY_BROKEN_MS = 60_000L

        /**
         * **Raise it with every change of what is hashed for the same packs and planet build**: [LiveTiles.withoutGlaciers] and
         * [LiveTiles.GLACIER_MIN_ZOOM], which pack answers in [LiveTiles.osm] or [LiveTiles.demAsync], the choice in `State.from`. The
         * hashes kept on disk are read again only under the same number.
         */
        private const val RULE = 1

        /** The block, its hash and a CRC-32. */
        private const val RECORD = 8 + TileHash.BYTES + 4
        const val CAP_MB = 64L

        /** Tiles a side of what one file holds. */
        private const val REGION = 64
        private const val MAX_KEPT = 400_000
        private const val MAX_STORES = 2_048
        private const val MAX_DRAWN = 100_000

        /** Per layer: what blocks near a pack come from, and the blocks found lacking or broken. */
        private const val MAX_GROUNDS = 100_000
        private const val MAX_SAME = 10_000
        private const val MAX_FAILED = 20_000

        private val NONE = ByteArray(0)
        private val NAME = Regex("(\\d{1,2})/(\\d{1,5})/(\\d{1,5})")
    }
}
