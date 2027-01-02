package io.github.jasondorjeshort.dystopo.app.online

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.CellSchemas
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

/** One HTTP response: status, body (empty for errors) and (T74) the response headers the fetcher reads, lower-case names. */
class HttpReply(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

/** The server could not be reached at all (no network, refused, connect timeout): the whole server backs off. */
class ConnectFailed(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A GET with short timeouts. Throws [ConnectFailed] when no connection was made, any other IOException after. */
fun interface HttpGet {
    fun get(url: String): HttpReply
}

/**
 * T628: one connect of [UrlConnectionGet] that takes [ms], as on a weak link, for the device test of it (`POST /debug/online/slow-connect`): the next one for
 * a URL with [part] in it. A server on the PC cannot do that to one connection alone: its system accepts all of them, or none. Debug builds only.
 */
class SlowConnect(val ms: Long, val part: String) {
    companion object {
        private val next = AtomicReference<SlowConnect?>()
        /** What the last one did: the URL's path, or null while it waits for its request. */
        @Volatile var met: String? = null
            private set

        fun set(slow: SlowConnect?) {
            check(io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG) { "debug builds only" }
            met = null
            next.set(slow)
        }

        fun json(): Map<String, Any?> = mapOf("pending" to next.get()?.let { mapOf("ms" to it.ms, "part" to it.part) }, "met" to met)

        internal fun hold(url: String, timeoutMs: Int) {
            val s = next.get() ?: return
            if (s.part !in url || !next.compareAndSet(s, null)) return
            met = url.substringAfter("://").substringAfter('/')
            Thread.sleep(minOf(s.ms, timeoutMs.toLong()))
            if (s.ms >= timeoutMs) throw SocketTimeoutException("failed to connect after ${timeoutMs}ms (slow-connect)")
        }
    }
}

/** [HttpGet] over [HttpURLConnection]. */
class UrlConnectionGet(private val connectTimeoutMs: Int = 3_000, private val readTimeoutMs: Int = 25_000) : HttpGet {
    override fun get(url: String): HttpReply {
        val conn = io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.open(url) // T79: plain http only to home-network hosts
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.useCaches = false
        try {
            try {
                SlowConnect.hold(url, connectTimeoutMs)
                conn.connect()
            } catch (e: IOException) {
                throw ConnectFailed("${e.javaClass.simpleName}: ${e.message}", e)
            }
            val status = conn.responseCode
            val body = if (status in 200..299) conn.inputStream.use { it.readBytes() } else ByteArray(0)
            val headers = listOf(OnlineFetcher.VERSION_HEADER, OnlineFetcher.SCHEMA_HEADER).mapNotNull { h -> conn.getHeaderField(h)?.let { h.lowercase() to it } }.toMap()
            return HttpReply(status, body, headers)
        } catch (e: IOException) {
            throw if (e !is ConnectFailed && foundNobody(e)) ConnectFailed("${e.javaClass.simpleName}: ${e.message}", e) else e
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /**
         * T628: whether [e], thrown while the answer was waited for, is a connect that failed all the same: a kept connection that the server had ended is
         * replaced by the system inside that wait, and its failed connect comes as a plain exception, a timeout known by its words alone.
         */
        internal fun foundNobody(e: IOException): Boolean =
            e is java.net.ConnectException || e is SocketTimeoutException && e.message.orEmpty().let { it.startsWith("failed to connect") || it.equals("connect timed out", ignoreCase = true) }
    }
}

/** T583b: asks a server what changed (`/blocks`): a POST of [ask]'s body, a GET without one. Throws an [IOException] when no answer comes. */
fun interface BlocksAsk {
    fun ask(url: String, body: ByteArray?): HttpReply
}

/** T583b: [BlocksAsk] over [HttpURLConnection]. The server answers within some 2.5 s whatever it has to work out. */
class UrlConnectionBlocksAsk(private val connectTimeoutMs: Int = 3_000, private val readTimeoutMs: Int = 10_000) : BlocksAsk {
    override fun ask(url: String, body: ByteArray?): HttpReply {
        val conn = io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.open(url) // it follows no redirect: a sign-in page is no listing
        try {
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val headers = conn.getHeaderField(UrlConnectionPieceGet.RETRY_AFTER)?.let { mapOf(UrlConnectionPieceGet.RETRY_AFTER to it) }.orEmpty()
            if (status != 200) return HttpReply(status, ByteArray(0), headers)
            val out = java.io.ByteArrayOutputStream()
            conn.inputStream.use { from ->
                val some = ByteArray(16_384)
                while (true) {
                    val n = from.read(some)
                    if (n < 0) break
                    out.write(some, 0, n)
                    if (out.size() > MOST_BYTES) throw IOException("over $MOST_BYTES bytes")
                }
            }
            return HttpReply(status, out.toByteArray(), headers)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        /** 4,096 blocks are a quarter of this. */
        const val MOST_BYTES = 1 shl 20
    }
}

/**
 * T583a: one request for a server's routing piece on its way. [reply] ends with the answer, whatever its status, or with an
 * [IOException]; [heard]: the server has begun to answer; [close] gives the request up, from any thread and without waiting for it.
 */
class PieceCall(val reply: CompletableFuture<HttpReply>, val heard: () -> Boolean = { reply.isDone }, val close: () -> Unit = {})

/** T583a: begins a GET at once and does not wait; no byte for [silenceMs] ends it. */
fun interface PieceGet {
    fun ask(url: String, silenceMs: Long): PieceCall
}

/**
 * T583a: [PieceGet] over [HttpURLConnection]. Unlike a tile's GET ([UrlConnectionGet]) it keeps the words of a refusal and
 * `Retry-After`, which say when to ask again, and its caller can leave at any moment.
 */
class UrlConnectionPieceGet : PieceGet {
    override fun ask(url: String, silenceMs: Long): PieceCall {
        val reply = CompletableFuture<HttpReply>()
        val heard = AtomicBoolean()
        val left = AtomicBoolean()
        val open = AtomicReference<HttpURLConnection?>()
        threads.execute {
            try {
                val conn = io.github.jasondorjeshort.dystopo.app.firstrun.CleartextPolicy.open(url)
                open.set(conn)
                try { reply.complete(read(conn, silenceMs.toInt(), heard, left)) } finally { conn.disconnect() }
            } catch (e: java.net.ConnectException) { // it was let in and dropped; Java's own second try found nobody
                reply.completeExceptionally(ConnectFailed("${e.javaClass.simpleName}: ${e.message}", e))
            } catch (e: Throwable) { // no memory for the body, too: the caller builds the piece itself
                reply.completeExceptionally(e as? IOException ?: IOException(e.toString(), e))
            }
        }
        return PieceCall(reply, heard::get) {
            left.set(true)
            open.get()?.let { c -> threads.execute { runCatching { c.disconnect() } } } // it may wait for the read it ends
        }
    }

    private fun read(conn: HttpURLConnection, silenceMs: Int, heard: AtomicBoolean, left: AtomicBoolean): HttpReply {
        fun stay() { if (left.get()) throw IOException("given up") }
        conn.connectTimeout = minOf(CONNECT_MS, silenceMs)
        conn.readTimeout = silenceMs
        conn.instanceFollowRedirects = false // a sign-in page is no piece
        conn.useCaches = false
        stay()
        try { conn.connect() } catch (e: IOException) { throw ConnectFailed("${e.javaClass.simpleName}: ${e.message}", e) }
        stay()
        val status = conn.responseCode
        heard.set(true)
        val headers = conn.getHeaderField(RETRY_AFTER)?.let { mapOf(RETRY_AFTER to it) }.orEmpty()
        val most = if (status == 200) MOST_BYTES else MOST_WORDS
        val said = conn.contentLength
        if (said > most) return HttpReply(status, ByteArray(0), headers) // no piece is that long, nor a refusal
        val body = if (status < 400) conn.inputStream else conn.errorStream
        if (said > 0) { // one buffer: a piece may be megabytes, and it lies beside a build's memory
            val all = ByteArray(said)
            var at = 0
            body?.use { from ->
                while (at < said) {
                    val n = from.read(all, at, minOf(16_384, said - at))
                    if (n < 0) break
                    stay()
                    at += n
                }
            }
            if (at < said) throw IOException("cut off after $at of $said bytes")
            return HttpReply(status, all, headers)
        }
        val out = java.io.ByteArrayOutputStream()
        body?.use { from ->
            val part = ByteArray(16_384)
            while (true) {
                val n = from.read(part)
                if (n < 0) break
                stay()
                if (out.size() + n > most) return HttpReply(status, ByteArray(0), headers)
                out.write(part, 0, n)
            }
        }
        return HttpReply(status, out.toByteArray(), headers)
    }

    companion object {
        const val RETRY_AFTER = "retry-after"
        const val CONNECT_MS = 3_000

        /** More than any piece has, so that an answer without an end does not fill the memory. */
        const val MOST_BYTES = 32 shl 20
        private const val MOST_WORDS = 64 shl 10
        private val threads = Executors.newCachedThreadPool { r -> Thread(r, "dystopo-piece-ask").apply { isDaemon = true } }
    }
}

/**
 * T95: what the fetcher asks about pinned areas of interest (on the phone [io.github.jasondorjeshort.dystopo.app.areas.Areas]):
 * their covers with the content versions their tiles were fetched at ([AreaPins.versions], [AreaPins.holds]).
 */
interface VersionPins {
    fun pins(): AreaPins

    /** [source]'s version of content [name] moves on from [old] (a known version): pins that never recorded one for it take [old]. */
    fun adopt(source: String, name: String, old: String) {}

    object None : VersionPins {
        override fun pins() = AreaPins.NONE
    }
}

/** T564 (ADR 0089 item 2): the schema of each stored map tile, by its cache key ([CellLedger] on the phone). */
interface SchemaMarks {
    /** The map tile just stored under [tileKey] is of [schema]; [MapSchema.UNKNOWN] takes an earlier mark off. */
    fun mark(tileKey: String, schema: MapSchema)

    /** The schema of the map tile stored under [tileKey]; null for a key that is not a map tile's. */
    fun schemaOf(tileKey: String): MapSchema?

    object None : SchemaMarks {
        override fun mark(tileKey: String, schema: MapSchema) {}
        override fun schemaOf(tileKey: String): MapSchema? = null
    }
}

/**
 * What an online lookup found: [Hit] (bytes, from the disk cache or the network), [Missing] (the server
 * has no such tile: ocean, outside its zooms) or [Unavailable] (network or server failure; try later).
 */
sealed class Fetch {
    /** T78: [source] is the cache key of the source that answered (a server, the phone's readers, or a peer phone). */
    class Hit(
        val bytes: ByteArray, val cached: Boolean, val source: String? = null,
        /** T572a, of a tile for a block: the copy it is of, `<source>/<route>[@<version>]`, and a map tile's schema. */
        val copy: String? = null, val schema: MapSchema? = null,
    ) : Fetch()
    object Missing : Fetch()
    /**
     * T573a: [reached]: the source itself answered, and it was no: so it is this tile and not the network. False where nobody knows.
     * T628: [awayMs]: no connection to the source was made, and it is marked down for so many ms more (0: it is not); null: it was something
     * else. [asked] false: nobody was asked for the tile, because of that mark: it says nothing of the tile and is no failure of it.
     */
    class Unavailable(val reason: String, val reached: Boolean = false, val awayMs: Long? = null, val asked: Boolean = true) : Fetch()
}

/**
 * Fetches tiles from a list of sources (T74: Dystopo servers, `devtool serve --live` or anything with the same
 * routes; the first is the primary, and T78 adds peer phones) through a [TileCache], so a tile is downloaded once
 * and served from disk afterwards, also offline. A tile comes from the first source that has it: the cache of each
 * source in order, then each source over the network in order (one that is backing off or remembers a 404 for the
 * tile is skipped).
 *
 * - Short timeouts and at most [maxInFlight] requests at once; concurrent requests for one tile share a fetch.
 * - A negative cache per source: a 404 is remembered for [missingTtlMs], any other failure of one tile for
 *   [failureTtlMs] (T628: but not a block's request whose connection broke off). When a source cannot be reached at all every lookup skips it for a backoff period
 *   (5 s doubling to 60 s), so a dead server or no network does not stall each tile on a timeout. T628: one failed
 *   connect does not do that to a source that answered for a tile within the last [FRESH_MS] (a weak link), a second in a row does.
 * - T74, content versions: a source's `GET /version` names what each route's tiles depend on (`dem`, `osm`,
 *   `assets`); cache keys carry it (`<source>/dem@<version>/z/x/y.png`), so a server whose DEM changed is
 *   seen at the next check (at most every [versionCheckMs], on a tile request or the probe) or at once from a
 *   fetched tile's `X-Dystopo-Version` header, and its old tiles are dropped while pack-derived caches are
 *   untouched. A source without `/version` (an older server, the phone's own readers) keeps unversioned keys.
 *   Known versions are kept in [versionFile], so cached tiles are found again offline after a restart.
 * - T74: an empty 200 for a glyph range is a miss, not cached (MapLibre fails an empty range).
 * - [state] says online / offline for the indicator; [generation] counts offline-to-online transitions
 *   (the map refreshes then, so tiles left blank while offline load).
 * - T78, peer phones (`peer://<host:port>`, [isPeer]): over the network they are asked before the other sources (a
 *   phone on the same Wi-Fi answers from its packs in milliseconds and costs no data), and each source counts the
 *   tiles and bytes it delivered (`sources[].fetched`, `.bytes` in [json]), so a download says where its bytes came from.
 * - T95, pinned areas and versions ([pins]): a pinned area records the content versions its tiles were fetched at. A
 *   version change keeps the `dem` and `osm` tiles a pin holds at the old version (the tiles made on the phone from
 *   the old DEM still go: they are made again from the kept DEM), and a lookup that misses the current version tries
 *   the versions the pins hold before the network, so a pinned area is served at its own version, online or not,
 *   until it is refreshed: a download of the area or the prefetch ahead on the route asks with `fresh` (the current
 *   version only, else the network), and [dropUnheld] then deletes what no pin holds any more.
 * - T564 (ADR 0089 item 2): a map tile's schema (`X-Dystopo-Schema`) goes to [schemas] beside the tile, never into its key. A
 *   server names itself in `/version` (`server`); [serverId] says who answered at an address last, kept in [versionFile] for
 *   every address, so two addresses of one server can be told to be one. Keys stay by address.
 */
class OnlineFetcher(
    val sources: List<String>,
    private val cache: TileCache,
    private val http: HttpGet = UrlConnectionGet(),
    private val maxInFlight: Int = 6,
    private val missingTtlMs: Long = 10 * 60_000L,
    private val failureTtlMs: Long = 30_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val versionFile: File? = null,
    private val versionCheckMs: Long = VERSION_CHECK_MS,
) {
    constructor(
        server: String, cache: TileCache, http: HttpGet = UrlConnectionGet(), maxInFlight: Int = 6,
        missingTtlMs: Long = 10 * 60_000L, failureTtlMs: Long = 30_000L, clock: () -> Long = System::currentTimeMillis,
        versionFile: File? = null, versionCheckMs: Long = VERSION_CHECK_MS,
    ) : this(listOf(server), cache, http, maxInFlight, missingTtlMs, failureTtlMs, clock, versionFile, versionCheckMs)

    init {
        require(sources.isNotEmpty()) { "at least one source" }
    }

    /** Called (on the thread that noticed it) when a source's content version changed: the map should reload. */
    @Volatile var onVersionChange: ((String) -> Unit)? = null

    /** T95: the pinned areas and the versions they hold (the phone's areas of interest by default; tests set their own). */
    @Volatile var pins: VersionPins = io.github.jasondorjeshort.dystopo.app.areas.Areas

    /** T564: where the schemas of fetched map tiles are kept (the phone's cell ledger). */
    @Volatile var schemas: SchemaMarks = SchemaMarks.None

    /** T565a: where the tiles held are read (the phone's one door, [OnlineService.heldReader]); [cache] is what this writes to and drops from. */
    @Volatile internal var held: HeldReader = LooseTiles(cache) { schemas }

    /** For the tests: the rename that puts [versionFile] in place ([ReplaceFile]). */
    internal var renameVersions: (File, File) -> Unit = ReplaceFile::atomicRename

    /** T564: address (a source's cache key) to the identity its server announced last; an address with none is known by itself. */
    private val serverIds = ConcurrentHashMap<String, String>()

    /** T564: the identity of the server at [sourceKey] (a source's cache key), also of one used before; null when it announced none. */
    fun serverId(sourceKey: String): String? = serverIds[sourceKey]

    /** One source: its address, cache key, content versions, reachability and negative cache. */
    inner class Source(val url: String) {
        val key: String = keyFor(url)
        val versions = ConcurrentHashMap<String, String>()
        val missingUntil = ConcurrentHashMap<String, Long>()
        val failedUntil = ConcurrentHashMap<String, Long>()
        @Volatile var downUntil = 0L
        @Volatile var backoffMs = 0L
        /** T628: connects that failed since the last answer. */
        val failedConnects = AtomicInteger()

        /** T628: when it last answered for a tile: that it said its version alone is no sign that tiles come. 0: never. */
        @Volatile var tileAnsweredAt = 0L
        @Volatile var reachable: Boolean? = null
        @Volatile var lastOkAt = 0L
        @Volatile var lastFailAt = 0L
        @Volatile var generation = 0
        @Volatile var versionCheckedAt = 0L
        /** False once `/version` answered 404 (asked again every [VERSION_UNSUPPORTED_RECHECK_MS]). */
        @Volatile var versionsSupported: Boolean? = null
        val versionChecking = AtomicBoolean()
        val versionChanges = AtomicLong()
        /** T78: tiles fetched from this source over the network, their bytes, and cache hits under its key. */
        val fetched = AtomicLong()
        val bytes = AtomicLong()
        val cacheHits = AtomicLong()
        val peer: Boolean get() = isPeer(url)

        fun base() = url.trimEnd('/')

        /** The cache key prefix of [route] (`<key>/<route>[@<version>]`). */
        fun prefix(route: String): String {
            val v = VERSION_OF[route]?.let { versions[it] }
            return if (v == null) "$key/$route" else "$key/$route@$v"
        }

        /** T95: the cache key prefix of [route] at content version [v] ("" for the keys from before versions were known). */
        fun prefixAt(route: String, v: String): String = if (v.isEmpty()) "$key/$route" else "$key/$route@$v"

        fun json(now: Long): Map<String, Any?> = linkedMapOf(
            "url" to url, "key" to key, "serverId" to serverIds[key], // T564
            "state" to when (reachable) { null -> "unknown"; true -> "online"; false -> "offline" },
            "versions" to versions.toSortedMap(), "versionsSupported" to versionsSupported,
            "msSinceVersionCheck" to if (versionCheckedAt == 0L) null else now - versionCheckedAt,
            "versionChanges" to versionChanges.get(),
            "backoffMs" to backoffMs, "retryInMs" to (downUntil - now).coerceAtLeast(0),
            "negativeCache" to mapOf("missing" to missingUntil.count { it.value > now }, "failed" to failedUntil.count { it.value > now }),
            "peer" to peer, "fetched" to fetched.get(), "bytes" to bytes.get(), "cacheHits" to cacheHits.get(), // T78
        )
    }

    val sourceList: List<Source> = sources.map { Source(it) }
    private val primary: Source get() = sourceList.first()

    /** T78: the order sources are asked over the network: peer phones first, then the rest in list order. */
    private val networkOrder: List<Source> = sourceList.sortedBy { if (it.peer) 0 else 1 }

    /** The primary source's address (the configured server; [DirectSources.SERVER] for the phone's own readers). */
    val server: String get() = primary.url

    /** Cache key prefix of the primary source: its address with path separators flattened. */
    val serverKey: String get() = primary.key

    private val permits = Semaphore(maxInFlight)
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<Fetch>>()

    val lastOkAt: Long get() = sourceList.maxOf { it.lastOkAt }
    val lastFailAt: Long get() = sourceList.maxOf { it.lastFailAt }
    @Volatile var lastError: String? = null
        private set

    /** Offline-to-online transitions so far, over every source. */
    val generation: Int get() = sourceList.sumOf { it.generation }

    val requests = AtomicLong()
    val cacheHits = AtomicLong()
    val fetches = AtomicLong()
    val fetchedBytes = AtomicLong()
    val notFound = AtomicLong()
    val errors = AtomicLong()
    /**
     * T391: the probe's own failures ([probe]), counted in [errors] too: the probe loop asks the server every few seconds
     * while it is unreachable, whatever else the app reads, so a reader that wants to know whether its own work went to the
     * network subtracts these (`GET /online` `fetcher.probeFailures`).
     */
    val probeFailures = AtomicLong()
    val negativeHits = AtomicLong()
    val backoffSkips = AtomicLong()
    val sharedFetches = AtomicLong()
    val emptyAsMissing = AtomicLong()
    val versionChecks = AtomicLong()
    /** T95: lookups answered at a version a pinned area holds; tiles kept at a version change; unreachable tiles dropped. */
    val pinnedHits = AtomicLong()
    val pinnedKept = AtomicLong()
    val unheldDropped = AtomicLong()
    private val fetchMs = AtomicLong()
    private val maxFetchMs = AtomicLong()
    private val recentErrors = ArrayDeque<String>()

    init {
        loadVersions()
    }

    /** `online` (some source answered), `offline` (none could be reached recently) or `unknown` (nothing tried yet). */
    val state: String
        get() = when {
            sourceList.any { it.reachable == true } -> "online"
            sourceList.all { it.reachable == null } -> "unknown"
            else -> "offline"
        }

    fun urlFor(route: String, path: String) = "${primary.base()}/$route/$path"

    /** The content version [name] (`dem`, `osm`, `assets`) of the primary source, when known. */
    fun version(name: String): String? = primary.versions[name]

    /** A short tag of the primary source's content versions, for URLs that must change with them (MapLibre's own cache). */
    val contentTag: String
        get() = primary.versions.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }.let { if (it.isEmpty()) "" else Integer.toHexString(it.hashCode()) }

    /** The cache key prefix for tiles made on the phone from the primary source's DEM (`<key>/<derived>[@<dem version>]`). */
    fun derivedPrefix(derived: String): String {
        maybeCheckVersions(primary) // so a tile made before the first tile fetch is not keyed without the version
        return primary.versions["dem"]?.let { "${primary.key}/$derived@$it" } ?: "${primary.key}/$derived"
    }

    /**
     * The tile at `<source>/<route>/<path>` (e.g. `dem`, `12/654/1431.png`): from the disk cache, else
     * fetched (unless the negative cache or the backoff says not to try now) and cached.
     *
     * T95: a miss at the current version tries the versions pinned areas hold before the network, unless [fresh]
     * (a download or the prefetch refreshing an area: the current version or nothing).
     */
    fun get(route: String, path: String, transform: (ByteArray) -> ByteArray = { it }, fresh: Boolean = false): Fetch {
        requests.incrementAndGet()
        for (s in sourceList) maybeCheckVersions(s)
        held.settled { currentVersion(route, path) ?: if (fresh) null else pinnedVersion(route, path) }?.let { return it }
        var unavailable: Fetch.Unavailable? = null
        for (s in networkOrder) {
            when (val f = getFrom(s, route, path, transform)) {
                is Fetch.Hit -> return f
                Fetch.Missing -> {}
                is Fetch.Unavailable -> if (unavailable == null) unavailable = f
            }
        }
        return unavailable ?: Fetch.Missing
    }

    /**
     * T254: tile [path] of [route] if the phone holds it: each source's cache at its current version, then the versions
     * pinned areas hold; null otherwise. Never the network, and nothing is recorded: no request, no negative-cache entry
     * (the wider-zoom fallback asks for the ancestors of a tile it could not fetch, [WiderZoom]).
     */
    fun cachedOnly(route: String, path: String): ByteArray? = held.settled { cachedNow(route, path) }

    private fun cachedNow(route: String, path: String): ByteArray? {
        for (s in sourceList) {
            held.read(s.prefix(route), path)?.let { if (!(it.isEmpty() && route in EMPTY_IS_MISS)) return it }
        }
        val name = VERSION_OF[route] ?: return null
        val p = pins.pins()
        if (p.isEmpty) return null
        for (s in sourceList) for (v in heldOrder(p, s.key, name, path)) { // T443c: newest first
            if (v == (s.versions[name] ?: "")) continue
            val bytes = held.read(s.prefixAt(route, v), path) ?: continue
            if (bytes.isNotEmpty()) return bytes
        }
        return null
    }

    /** T254: true when [cachedOnly] would find tile [path] of [route] (the current versions without reading the bytes). */
    fun hasCached(route: String, path: String): Boolean =
        held.settledYes { sourceList.any { held.has(it.prefix(route), path) } || (!pins.pins().isEmpty && cachedNow(route, path) != null) }

    /**
     * T572a: tile [path] of [route] from [source] (its key) alone, at the version it has now, for a download that saves it in a
     * block: held already, else over the network and **not stored here**. The answer says which copy it is of and its schema.
     * T573a: [fresh]: over the network although it is held, for the refresh of a block whose source names no version.
     */
    fun getForBlock(source: String, route: String, path: String, fresh: Boolean = false): Fetch {
        val s = sourceList.firstOrNull { it.key == source } ?: return Fetch.Unavailable("no source $source")
        requests.incrementAndGet()
        maybeCheckVersions(s)
        val copy = s.prefix(route)
        if (!fresh) held.read(copy, path)?.let {
            cacheHits.incrementAndGet()
            s.cacheHits.incrementAndGet()
            return Fetch.Hit(it, cached = true, source = s.key, copy = copy, schema = held.schema(copy, path))
        }
        return getFrom(s, route, path, { b -> if (route == "osm") gunzipIfNeeded(b) else b }, store = false)
    }

    /** T583b: how a server is asked what changed. */
    @Volatile internal var blocksAsk: BlocksAsk = UrlConnectionBlocksAsk()

    /**
     * T583b: what the server [source] (its key) says at `/blocks[path]`, to the ask [body], or to none; null for whatever is no good answer: the
     * caller goes on as with a server that has no such thing. Nothing here counts as a failure of the source or of a tile. A 429 with a short
     * `Retry-After` is asked once more, after [pause], which waits so many ms and says whether to go on. The public vector source and a phone nearby have no listing and are not asked.
     */
    internal fun askBlocks(source: String, path: String = "", body: ByteArray? = null, pause: (Long) -> Boolean): ByteArray? {
        val s = sourceList.firstOrNull { it.key == source }?.takeIf { !it.peer && it.url != DirectSources.SERVER } ?: return null
        for (again in listOf(true, false)) {
            if (clock() < s.downUntil) return null
            val reply = try { blocksAsk.ask("${s.base()}/blocks$path", body) } catch (_: Exception) { return null }
            if (reply.status == 200) return reply.body
            val after = reply.headers[UrlConnectionPieceGet.RETRY_AFTER]?.trim()?.toLongOrNull()?.takeIf { again && reply.status == 429 && it in 0..MOST_BLOCKS_WAIT_S } ?: return null
            if (!pause(after * 1_000)) return null
        }
        return null
    }

    /** [store] false: the bytes are only given back. A view that shares the flight of such a request stores nothing either. */
    private fun getFrom(s: Source, route: String, path: String, transform: (ByteArray) -> ByteArray, store: Boolean = true): Fetch {
        val tile = "$route/$path"
        val now = clock()
        s.missingUntil[tile]?.let { if (now < it) { negativeHits.incrementAndGet(); return Fetch.Missing } else s.missingUntil.remove(tile) }
        s.failedUntil[tile]?.let { if (now < it) { negativeHits.incrementAndGet(); return Fetch.Unavailable("failed recently") } else s.failedUntil.remove(tile) }
        skipped(s, now)?.let { return it }
        val flightKey = "${s.key}/$tile"
        val mine = CompletableFuture<Fetch>()
        val running = inFlight.putIfAbsent(flightKey, mine)
        if (running != null) {
            sharedFetches.incrementAndGet()
            return try {
                running.get(60, TimeUnit.SECONDS)
            } catch (e: ExecutionException) {
                Fetch.Unavailable(e.cause?.message ?: "fetch failed")
            } catch (e: Exception) {
                Fetch.Unavailable(e.message ?: e.javaClass.simpleName)
            }
        }
        try {
            val result = fetch(s, route, path, transform, store)
            mine.complete(result)
            return result
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            inFlight.remove(flightKey, mine)
        }
    }

    /** The answer without a request while [s] is marked down at [now], or null. */
    private fun skipped(s: Source, now: Long): Fetch.Unavailable? {
        val left = s.downUntil - now
        if (left <= 0L) return null
        backoffSkips.incrementAndGet()
        return Fetch.Unavailable("server unreachable (retry in ${left / 1000 + 1} s): $lastError", awayMs = left, asked = false)
    }

    private fun fetch(s: Source, route: String, path: String, transform: (ByteArray) -> ByteArray, store: Boolean): Fetch {
        val tile = "$route/$path"
        val url = "${s.base()}/$route/$path"
        permits.acquire()
        val started = System.nanoTime()
        try {
            // Another thread may have gone offline while this one waited for a permit.
            skipped(s, clock())?.let { return it }
            val reply = http.get(url)
            noteReachable(s)
            s.tileAnsweredAt = clock()
            return when (reply.status) {
                in 200..299 -> {
                    fetches.incrementAndGet()
                    fetchedBytes.addAndGet(reply.body.size.toLong())
                    // T74: a fetched tile names its route's content version; a new one drops the source's older tiles.
                    reply.headers[VERSION_HEADER.lowercase()]?.let { v -> VERSION_OF[route]?.let { name -> applyVersions(s, mapOf(name to v)) } }
                    if (reply.body.isEmpty() && route in EMPTY_IS_MISS) {
                        // T74: an empty 200 for a glyph range is a broken answer (MapLibre fails it), not a range: a miss, not cached.
                        emptyAsMissing.incrementAndGet()
                        s.missingUntil[tile] = clock() + missingTtlMs
                        return Fetch.Missing
                    }
                    val bytes = transform(reply.body)
                    val schema = if (route == "osm") CellSchemas.ofKey(reply.headers[SCHEMA_HEADER.lowercase()]) else null // T564
                    // T572a: of the version its own answer names, though another answer moved the source on meanwhile.
                    val copy = reply.headers[VERSION_HEADER.lowercase()]?.takeIf { !store && route in VERSION_OF && SAFE_VERSION.matches(it) }?.let { s.prefixAt(route, it) } ?: s.prefix(route)
                    if (store) {
                        cache.put("$copy/$path", bytes)
                        if (schema != null) schemas.mark("$copy/$path", schema)
                    }
                    s.fetched.incrementAndGet()
                    s.bytes.addAndGet(reply.body.size.toLong())
                    Fetch.Hit(bytes, cached = false, source = s.key, copy = copy, schema = schema)
                }
                404, 410 -> {
                    notFound.incrementAndGet()
                    s.missingUntil[tile] = clock() + missingTtlMs
                    Fetch.Missing
                }
                else -> {
                    noteError(s, "HTTP ${reply.status} for $url")
                    s.failedUntil[tile] = clock() + failureTtlMs
                    Fetch.Unavailable("HTTP ${reply.status}", reached = reply.status !in AWAY)
                }
            }
        } catch (e: ConnectFailed) {
            noteUnreachable(s, e.message ?: "connect failed")
            return Fetch.Unavailable("server unreachable: ${e.message}", awayMs = (s.downUntil - clock()).coerceAtLeast(0L))
        } catch (e: IOException) {
            // Connected, then the read failed or timed out: this tile is the problem, not the whole server.
            noteError(s, "${e.javaClass.simpleName}: ${e.message} for $url")
            // T628: a download asks twice for a block at most, and its second time is to be a request: a connection that broke off is often a short outage's.
            if (store || e is SocketTimeoutException) s.failedUntil[tile] = clock() + failureTtlMs
            return Fetch.Unavailable(e.message ?: e.javaClass.simpleName)
        } finally {
            val ms = (System.nanoTime() - started) / 1_000_000
            fetchMs.addAndGet(ms)
            maxFetchMs.accumulateAndGet(ms, ::maxOf)
            permits.release()
        }
    }

    /** Tile [path] of [route] as the phone holds it at the version a source has now, or null. */
    private fun currentVersion(route: String, path: String): Fetch.Hit? {
        for (s in sourceList) {
            held.read(s.prefix(route), path)?.let {
                if (!(it.isEmpty() && route in EMPTY_IS_MISS)) {
                    cacheHits.incrementAndGet()
                    s.cacheHits.incrementAndGet()
                    return Fetch.Hit(it, cached = true, source = s.key)
                }
            }
        }
        return null
    }

    /** T95: tile [path] of [route] under a version a pinned area holds (not the current one), or null. T443c: the newest first ([heldOrder]). */
    private fun pinnedVersion(route: String, path: String): Fetch.Hit? {
        val name = VERSION_OF[route] ?: return null
        val p = pins.pins()
        if (p.isEmpty) return null
        for (s in sourceList) for (v in heldOrder(p, s.key, name, path)) {
            if (v == (s.versions[name] ?: "")) continue
            val copy = s.prefixAt(route, v)
            if (!held.has(copy, path)) continue
            val bytes = held.read(copy, path) ?: continue
            if (bytes.isEmpty() && route in EMPTY_IS_MISS) continue
            cacheHits.incrementAndGet()
            pinnedHits.incrementAndGet()
            s.cacheHits.incrementAndGet()
            return Fetch.Hit(bytes, cached = true, source = s.key)
        }
        return null
    }

    // T443c
    /**
     * T443c (ADR 0060, Consistency: "a tile is served at the newest version present for its cell"): the versions pins hold for
     * tile [path] (`z/x/y.ext`) of content [name] from [source], newest first: those of its cell ([AreaPins.versionsAt]: the
     * ledger's, ordered by fetched-at, [newestHeld]; else the covers' holding the tile), then every other version a pin holds,
     * as before T443c. So a refreshed tile is served before an older one a pack's area or a corridor holds over it.
     */
    private fun heldOrder(p: AreaPins, source: String, name: String, path: String): List<String> {
        val all = p.versions(source, name)
        val t = tileOfPath(path) ?: return all.toList()
        val at = p.versionsAt(source, name, t.first, t.second, t.third).asReversed()
        return if (at.isEmpty()) all.toList() else at + all.filter { it !in at }
    }

    /**
     * T443c (`GET /areas/cells` `servedAt`): where [get] reads tile [path] of [route] now with no network: the source, the version
     * (`current` when it is the source's current one) and the cache key; null when the phone holds it at no version.
     */
    fun servedAt(route: String, path: String): Map<String, Any?>? = held.settled { servedNow(route, path) }

    private fun servedNow(route: String, path: String): Map<String, Any?>? {
        val name = VERSION_OF[route]
        for (s in sourceList) {
            val c = s.prefix(route)
            if (held.has(c, path)) return linkedMapOf("source" to s.key, "version" to (name?.let { s.versions[it] } ?: ""), "current" to true, "key" to "$c/$path", "schema" to held.schema(c, path)?.key)
        }
        if (name == null) return null
        val p = pins.pins()
        if (p.isEmpty) return null
        for (s in sourceList) for (v in heldOrder(p, s.key, name, path)) {
            if (v == (s.versions[name] ?: "")) continue
            val c = s.prefixAt(route, v)
            if (held.has(c, path)) return linkedMapOf("source" to s.key, "version" to v, "current" to false, "key" to "$c/$path", "schema" to held.schema(c, path)?.key)
        }
        return null
    }
    // end T443c

    /** T95: every source's content versions of the tile routes (`dem`, `osm`) now, "" where it has none: what a pinned area records. */
    fun currentVersions(): Map<String, Map<String, String>> =
        sourceList.associate { s -> s.key to PINNED_NAMES.associateWith { s.versions[it] ?: "" } }

    /**
     * T95: deletes the cached tiles no lookup reaches any more: a source's `dem` and `osm` tiles of a version that is
     * neither its current one nor one a pin holds for the tile (an area refreshed, unpinned or removed), and tiles
     * made on the phone from a DEM version that is not current. Sources without versions are left alone. Returns how
     * many went. T443c (ADR 0060, S1): per cell where the ledger knows it: the pins' per-cell view ([newestHeld], which `Areas`
     * gives its pins) holds a cell at its newest version alone, so a cell made whole at a newer version lets its older tiles go,
     * while a cell not refreshed yet keeps its version (an Update cut short holds both, cell by cell).
     */
    fun dropUnheld(): Int {
        val p = pins.pins()
        var n = 0
        for (s in sourceList) {
            val current = HashMap(s.versions)
            if (current.isEmpty()) continue
            n += cache.clearWhere { k ->
                val parts = k.split('/', limit = 3)
                if (parts.size < 3 || parts[0] != s.key) return@clearWhere false
                val route = parts[1].substringBefore('@')
                val v = parts[1].substringAfter('@', "")
                val derived = DERIVED_FROM_DEM.any { route.startsWith(it) }
                val name = if (derived) "dem" else VERSION_OF[route]?.takeIf { it in PINNED_NAMES } ?: return@clearWhere false
                val cur = current[name] ?: return@clearWhere false
                when {
                    v == cur -> false
                    derived -> true
                    else -> AreaPins.tileOf(k)?.let { (z, x, y) -> !p.holds(s.key, name, v, z, x, y) } ?: true
                }
            }
        }
        unheldDropped.addAndGet(n.toLong())
        return n
    }

    /**
     * T95: deletes the tiles made on the phone (contours, shade) at each source's current DEM version whose tile
     * [inCover] holds: after an area was refreshed they may have been made from the older DEM a pin served.
     */
    fun dropDerived(inCover: (Int, Int, Int) -> Boolean): Int = sourceList.sumOf { s ->
        val cur = s.versions["dem"] ?: ""
        cache.clearWhere { k ->
            val parts = k.split('/', limit = 3)
            if (parts.size < 3 || parts[0] != s.key) return@clearWhere false
            val route = parts[1].substringBefore('@')
            DERIVED_FROM_DEM.any { route.startsWith(it) } && parts[1].substringAfter('@', "") == cur &&
                AreaPins.tileOf(k)?.let { (z, x, y) -> inCover(z, x, y) } == true
        }
    }

    // ---- T74: content versions ----

    /** Asks [s] for `/version` when the last answer is older than [versionCheckMs] (one thread at a time; others go on). */
    private fun maybeCheckVersions(s: Source, force: Boolean = false) {
        val every = if (s.versionsSupported == false) VERSION_UNSUPPORTED_RECHECK_MS else versionCheckMs
        if (!force && clock() - s.versionCheckedAt < every) return
        if (clock() < s.downUntil) return
        if (!s.versionChecking.compareAndSet(false, true)) return
        try {
            if (!force && clock() - s.versionCheckedAt < every) return
            s.versionCheckedAt = clock()
            versionChecks.incrementAndGet()
            val reply = http.get("${s.base()}/version")
            noteReachable(s)
            when (reply.status) {
                200 -> {
                    s.versionsSupported = true
                    val m = runCatching { MiniJson.parseObject(reply.body.decodeToString()) }.getOrNull() ?: return
                    applyVersions(s, m.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())
                    applyServerId(s, m["server"] as? String)
                }
                404, 410 -> { s.versionsSupported = false; applyServerId(s, null) }
            }
        } catch (e: ConnectFailed) {
            noteUnreachable(s, "version: ${e.message}")
        } catch (_: IOException) {
            // A slow answer: keep the versions we have and ask again at the next interval.
        } finally {
            s.versionChecking.set(false)
        }
    }

    /** T564: what [s] says it is now; null (an older server, or what is no identity) leaves it known by its address. */
    private fun applyServerId(s: Source, id: String?) {
        val now = id?.takeIf { SAFE_SERVER_ID.matches(it) }
        val before = if (now == null) serverIds.remove(s.key) else serverIds.put(s.key, now)
        if (before != now) saveVersions()
    }

    /** Asks every source for its versions now (the probe; `POST /online/retry`). */
    fun checkVersions() = sourceList.forEach { maybeCheckVersions(it, force = true) }

    /** Takes [found] versions of [s]; a changed one drops the source's tiles of the old version (and, for `dem`, what was derived from them). */
    private fun applyVersions(s: Source, found: Map<String, String>) {
        var changed = false
        synchronized(s) {
            for ((name, v) in found) {
                if (name !in VERSION_NAMES || !SAFE_VERSION.matches(v)) continue
                val old = s.versions.put(name, v)
                if (old == v) continue
                changed = true
                if (old != null) s.versionChanges.incrementAndGet()
                // T95: before the drop, so areas recorded before T95 keep their tiles (a first version learnt adopts nothing).
                if (name in PINNED_NAMES && old != null) runCatching { pins.adopt(s.key, name, old) }
                dropOld(s, name, old)
            }
        }
        if (changed) {
            saveVersions()
            onVersionChange?.invoke(s.url)
        }
    }

    /**
     * Deletes [s]'s cached tiles of content [name] at version [old] (null: the keys from before versions were
     * known): `<key>/<route>@<old>/...` for the routes that depend on it, and for `dem` also the tiles derived
     * on the phone (`<key>/contours-...@<old>/`, `<key>/shade-...@<old>/`). T95: except the fetched tiles a pinned
     * area holds at [old] ([AreaPins.holds]), which lookups find through the pins' versions until it is refreshed.
     *
     * T249 (T242's follow-up): while the cache's index is built the drop waits for it on a thread of its own
     * ([TileCache.whenReady]), not on the thread that checked the version (a tile request's, for a whole walk).
     */
    private fun dropOld(s: Source, name: String, old: String?) {
        if (!cache.ready) {
            versionDropsDeferred.incrementAndGet()
            cache.whenReady("version-drop-${s.key}-$name") { runCatching { dropOldNow(s, name, old) } }
            return
        }
        dropOldNow(s, name, old)
    }

    /** T249: [dropOld]s that waited for the cache's index on their own thread. */
    val versionDropsDeferred = java.util.concurrent.atomic.AtomicLong()

    private fun dropOldNow(s: Source, name: String, old: String?) {
        val routes = VERSION_OF.filterValues { it == name }.keys
        val p = runCatching { pins.pins() }.getOrDefault(AreaPins.NONE)
        val oldV = old ?: ""
        var kept = 0L
        cache.clearWhere { k ->
            val parts = k.split('/', limit = 3)
            if (parts.size < 3 || parts[0] != s.key) return@clearWhere false
            val seg = parts[1]
            val route = seg.substringBefore('@')
            val fetched = route in routes
            val depends = fetched || (name == "dem" && DERIVED_FROM_DEM.any { route.startsWith(it) })
            if (!depends || seg.substringAfter('@', "") != oldV) return@clearWhere false
            if (fetched && AreaPins.tileOf(k)?.let { (z, x, y) -> p.holds(s.key, name, oldV, z, x, y) } == true) {
                kept++
                return@clearWhere false
            }
            true
        }
        pinnedKept.addAndGet(kept)
    }

    private fun loadVersions() {
        val f = versionFile ?: return
        val all = runCatching { MiniJson.parseObject(f.readText()) }.getOrNull() ?: return
        (all[SERVERS_KEY] as? Map<*, *>)?.forEach { (k, v) -> if (k is String && v is String && SAFE_SERVER_ID.matches(v)) serverIds[k] = v } // T564
        for (s in sourceList) {
            (all[s.key] as? Map<*, *>)?.forEach { (k, v) -> if (k is String && v is String && k in VERSION_NAMES && SAFE_VERSION.matches(v)) s.versions[k] = v }
        }
    }

    @Synchronized
    private fun saveVersions() {
        val f = versionFile ?: return
        try {
            val all = HashMap<String, Any?>(runCatching { MiniJson.parseObject(f.readText()) }.getOrNull().orEmpty())
            for (s in sourceList) all[s.key] = s.versions.toSortedMap()
            // T564: the table of the file with this fetcher's own addresses anew (another fetcher may have written since)
            val servers = java.util.TreeMap<String, Any?>()
            (all[SERVERS_KEY] as? Map<*, *>)?.forEach { (k, v) -> if (k is String) servers[k] = v }
            for (s in sourceList) serverIds[s.key].let { if (it == null) servers.remove(s.key) else servers[s.key] = it }
            if (servers.isEmpty()) all.remove(SERVERS_KEY) else all[SERVERS_KEY] = servers
            f.parentFile?.mkdirs()
            ReplaceFile.write(f, MiniJson.encode(all), renameVersions)
        } catch (e: Exception) {
            // The old file stands; the versions and ids in memory hold until the process ends, and the next change saves again.
            runCatching { Log.w(TAG, "content versions not saved: ${e.message}") } // no log in the unit tests
        }
    }

    /** A cheap request that only checks the primary source answers (`/live/info`); updates [state]. Returns the body or null. */
    fun probe(path: String = "live/info"): ByteArray? {
        val s = primary
        // No backoff check: the probe is what notices the network coming back while the map is quiet.
        return try {
            val reply = http.get("${s.base()}/$path")
            noteReachable(s)
            reply.body.takeIf { reply.status in 200..299 }
        } catch (e: IOException) {
            // `/live/info` is instant on a working server: any failure (refused, timeout) means unreachable.
            probeFailures.incrementAndGet() // T391
            noteUnreachable(s, "probe: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /**
     * T41: forgets the negative cache entries (404s and failed tiles) at least [minAgeMs] old, so a view the
     * map moves to asks the server again instead of staying blank for up to ten minutes. Younger entries
     * stay, so the tiles of one view are not re-requested on every small pan. Returns how many went.
     */
    fun retryNegative(minAgeMs: Long = NEGATIVE_RETRY_AGE_MS): Int {
        val now = clock()
        fun sweep(map: ConcurrentHashMap<String, Long>, ttl: Long): Int {
            var n = 0
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val until = it.next().value
                if (until <= now || now - (until - ttl) >= minAgeMs) { it.remove(); n++ }
            }
            return n
        }
        val n = sourceList.sumOf { sweep(it.missingUntil, missingTtlMs) + sweep(it.failedUntil, failureTtlMs) }
        negativeRetried.addAndGet(n.toLong())
        return n
    }

    val negativeRetried = AtomicLong()

    /** Lets the next lookup try the network at once (connectivity came back). */
    fun retryNow() {
        for (s in sourceList) {
            s.downUntil = 0L
            s.failedUntil.clear()
        }
    }

    private fun noteReachable(s: Source) {
        s.lastOkAt = clock()
        s.failedConnects.set(0)
        s.backoffMs = 0L
        s.downUntil = 0L
        if (s.reachable == false) {
            s.generation++
            s.failedUntil.clear()
        }
        s.reachable = true
    }

    private fun noteUnreachable(s: Source, message: String) {
        // Several requests failing together count once: the backoff grows per attempt, not per thread.
        val now = clock()
        // T628: one slow connect among many that are answered is not the server's end: what waits for it goes out all the same.
        if (s.failedConnects.incrementAndGet() == 1 && s.tileAnsweredAt != 0L && now - s.tileAnsweredAt in 0..FRESH_MS) return noteError(s, "one connect failed: $message")
        if (now >= s.downUntil) {
            s.backoffMs = if (s.backoffMs == 0L) 5_000L else minOf(s.backoffMs * 2, 60_000L)
            s.downUntil = now + s.backoffMs
        }
        s.reachable = false
        noteError(s, "unreachable: $message")
    }

    private fun noteError(s: Source, message: String) {
        errors.incrementAndGet()
        s.lastFailAt = clock()
        lastError = message
        synchronized(recentErrors) {
            recentErrors.addLast(message)
            while (recentErrors.size > 8) recentErrors.removeFirst()
        }
    }

    fun json(): Map<String, Any?> {
        val now = clock()
        val n = fetches.get() + notFound.get()
        val p = primary
        return linkedMapOf(
            "server" to server, "state" to state, "generation" to generation,
            "sources" to sourceList.map { it.json(now) }, // T74
            "versions" to p.versions.toSortedMap(),
            "serverIds" to serverIds.toSortedMap(), // T564
            "requests" to requests.get(), "cacheHits" to cacheHits.get(), "fetches" to fetches.get(),
            "fetchedBytes" to fetchedBytes.get(), "notFound" to notFound.get(), "errors" to errors.get(), "probeFailures" to probeFailures.get(), // T391
            "negativeCacheHits" to negativeHits.get(), "negativeRetried" to negativeRetried.get(), "backoffSkips" to backoffSkips.get(), "sharedFetches" to sharedFetches.get(),
            "emptyAnswersAsMissing" to emptyAsMissing.get(), "versionChecks" to versionChecks.get(), // T74
            "pinnedHits" to pinnedHits.get(), "pinnedKept" to pinnedKept.get(), "unheldDropped" to unheldDropped.get(), // T95
            "versionDropsDeferred" to versionDropsDeferred.get(), // T249
            "inFlight" to inFlight.size, "maxInFlight" to maxInFlight,
            "fetchMsAvg" to if (n == 0L) null else fetchMs.get() / n, "fetchMsMax" to maxFetchMs.get(),
            "negativeCache" to mapOf("missing" to sourceList.sumOf { s -> s.missingUntil.count { it.value > now } }, "failed" to sourceList.sumOf { s -> s.failedUntil.count { it.value > now } }),
            "backoffMs" to p.backoffMs, "retryInMs" to (p.downUntil - now).coerceAtLeast(0),
            "msSinceOk" to if (lastOkAt == 0L) null else now - lastOkAt,
            "msSinceFailure" to if (lastFailAt == 0L) null else now - lastFailAt,
            "lastError" to lastError,
            "recentErrors" to synchronized(recentErrors) { recentErrors.toList() },
        )
    }

    companion object {
        /** Negative entries at least this old are retried when the view changes (T41). */
        const val NEGATIVE_RETRY_AGE_MS = 15_000L

        /** T628: a source that answered for a tile so lately is not marked down for one failed connect. */
        const val FRESH_MS = 10_000L

        /** T74: how often a tile request may ask a source for `/version`. */
        const val VERSION_CHECK_MS = 15_000L

        /** T74: a source without `/version` is asked again this rarely. */
        const val VERSION_UNSUPPORTED_RECHECK_MS = 10 * 60_000L

        /** T74: the response header with a tile route's content version (the server's `LiveTiles.VERSION_HEADER`). */
        const val VERSION_HEADER = "X-Dystopo-Version"

        /** T583b: the longest `Retry-After` that is waited out when a server is asked what changed. */
        private const val MOST_BLOCKS_WAIT_S = 10L

        /** T564: the response header with a map tile's schema (the server's `LiveTiles.SCHEMA_HEADER`). */
        const val SCHEMA_HEADER = "X-Dystopo-Schema"

        /** T564: the address-to-identity table's key in the versions file; no address has it ([keyFor] writes `@` as `_`), and an older app keeps it as it is. */
        const val SERVERS_KEY = "@servers"
        private const val TAG = "Dystopo"
        private val SAFE_SERVER_ID = Regex("[A-Za-z0-9_-]{8,64}")

        /** T573a: answers that a source gives, or something before it, while it is not there: they say nothing of the tile. */
        private val AWAY = setOf(408, 429, 502, 503, 504)

        /** T74: which content version a route's tiles depend on. */
        val VERSION_OF = mapOf("dem" to "dem", "osm" to "osm", "glyphs" to "assets")
        private val VERSION_NAMES = setOf("dem", "osm", "assets")

        /** T95: the content versions a pinned area records and keeps (the style assets are bundled in the app). */
        val PINNED_NAMES = listOf("dem", "osm")

        /** T74: cache directories made on the phone from a source's DEM (contours, shade): dropped with its old DEM version. */
        val DERIVED_FROM_DEM = listOf("contours-", "shade-")

        /** Routes where an empty 200 is a broken answer, not content (an empty vector tile is open ocean; an empty glyph range is an error). */
        private val EMPTY_IS_MISS = setOf("glyphs")

        private val SAFE_VERSION = Regex("[A-Za-z0-9._-]{1,64}")

        // T443c
        /**
         * T443c (ADR 0060, S1: "`dropUnheld` per cell, when its mask is whole at the new version"): the versions cell [key] is held
         * at for the pins ([io.github.jasondorjeshort.dystopo.areas.CellVersionView]), from its live [records]: the newest made whole
         * ([io.github.jasondorjeshort.dystopo.areas.CellVersions.held]'s order, by fetched-at), with any other made whole at the same
         * moment (the ledger's first build dates every version of a cell by its area, so there it cannot tell which is newer and keeps
         * both). A version made whole earlier than the newest is no longer held: its tiles are not served and `dropUnheld` frees them.
         * Null when no record of the cell was made whole (the covers' versions apply).
         */
        fun newestHeld(key: io.github.jasondorjeshort.dystopo.areas.CellKey, records: List<io.github.jasondorjeshort.dystopo.areas.CellRecord>): io.github.jasondorjeshort.dystopo.areas.CellVersionsHeld? {
            val held = io.github.jasondorjeshort.dystopo.areas.CellVersions.held(key, records) ?: return null
            if (held.versions.size == 1) return held
            val at = HashMap<String, Long>()
            for (r in records) if (r.key == key && !r.removed && r.fetchedAtMs > 0) at[r.version] = maxOf(at[r.version] ?: 0L, r.fetchedAtMs)
            val top = at[held.newest] ?: return held
            return io.github.jasondorjeshort.dystopo.areas.CellVersionsHeld(key, held.versions.filter { at[it] == top })
        }

        /** T443c: tile z/x/y of a tile path `z/x/y.ext`, or null. */
        fun tileOfPath(path: String): Triple<Int, Int, Int>? {
            val p = path.split('/')
            if (p.size != 3) return null
            val z = p[0].toIntOrNull() ?: return null
            val x = p[1].toIntOrNull() ?: return null
            val y = p[2].substringBefore('.').toIntOrNull() ?: return null
            return if (z in 0..30 && x >= 0 && y >= 0) Triple(z, x, y) else null
        }
        // end T443c

        /** T78: a peer phone's source URL (`peer://<host:port>`, [io.github.jasondorjeshort.dystopo.app.share.PeerSources]). */
        fun isPeer(url: String) = url.startsWith("peer://")

        /** A path-safe cache directory name for [server]: `http://10.0.2.2:8765` becomes `10.0.2.2_8765`. */
        fun keyFor(server: String): String =
            server.substringAfter("://").trimEnd('/').map { if (it.isLetterOrDigit() || it == '.' || it == '-') it else '_' }.joinToString("")
                .trim('.').ifEmpty { "server" }.take(80)

        /** Undoes gzip if [bytes] start with the gzip magic (vector tiles may arrive compressed). */
        fun gunzipIfNeeded(bytes: ByteArray): ByteArray =
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } else bytes
    }
}
