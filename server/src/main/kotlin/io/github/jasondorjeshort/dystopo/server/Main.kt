package io.github.jasondorjeshort.dystopo.server

import com.sun.net.httpserver.HttpServer
import io.github.jasondorjeshort.dystopo.server.BuildRoutes
import io.github.jasondorjeshort.dystopo.server.Caches
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import io.github.jasondorjeshort.dystopo.server.OverpassSource
import io.github.jasondorjeshort.dystopo.server.SyncRoutes
import io.github.jasondorjeshort.dystopo.server.TilebuildProcess
import io.github.jasondorjeshort.dystopo.server.Extracts
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The standalone Dystopo server (T52): the live routes of `devtool serve --live` ([LiveTiles]: packs
 * first, else live DEM and OpenFreeMap; `/build`; `/out/`; the `/sync` peer; `/catalog`; attribution)
 * behind a config file ([ServerConfig]), with JSON logs, `/healthz`, a bearer token on `/build` and
 * `/sync`, a CORS allowlist ([Gate]) and a graceful shutdown on SIGTERM. Usage:
 *
 *     server [--config server.json] [--print-config]
 *     server [--config server.json] --add-user <id> | --remove-user <id> | --list-users | --new-admin-token
 *
 * T67: the config's `users` each get their own sync replica, `adminToken` reaches `/admin/users`
 * ([UserAdmin], which also runs the user flags above), and `/sync/share` makes read-only trip links.
 * The config file is `--config`, else `DYSTOPO_SERVER_CONFIG`, else `config/server.json` in the
 * distribution when present, else the defaults. docs/SERVER.md has the details.
 */
fun main(args: Array<String>) {
    System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8))
    System.setErr(PrintStream(FileOutputStream(FileDescriptor.err), true, Charsets.UTF_8))
    val log = JsonLog()
    val usage = "usage: server [--config <file.json>] [--print-config | --add-user <id> | --remove-user <id> | --list-users | --new-admin-token]"
    val (userCommand, configFile, printConfig) = try {
        val (cmd, rest) = UserAdmin.parse(args)
        // T67: --add-user and --new-admin-token may create the config file they name.
        if (cmd is UserAdmin.Command.Add || cmd is UserAdmin.Command.NewAdminToken) {
            configArg(rest)?.let { f -> if (!f.exists()) { f.absoluteFile.parentFile?.mkdirs(); f.writeText("{}\n") } }
        }
        val (file, print) = parseArgs(rest)
        Triple(cmd, file, print)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println(usage)
        exitProcess(2)
    }
    if (userCommand != null) {
        val file = configFile ?: run {
            System.err.println("the user flags edit a config file: pass --config <file.json> (or DYSTOPO_SERVER_CONFIG)")
            exitProcess(2)
        }
        try {
            println(JsonWriter.write(UserAdmin.run(userCommand, file)))
            return
        } catch (e: Exception) {
            System.err.println(JsonWriter.write(mapOf("error" to (e.message?.lineSequence()?.first() ?: e.toString()))))
            exitProcess(2)
        }
    }
    val config = try {
        configFile?.let { ServerConfig.load(it) } ?: ServerConfig()
    } catch (e: Exception) {
        val why = if (e is SerializationException || e is IllegalArgumentException) e.message?.lineSequence()?.first() else e.toString()
        log.error("config_invalid", mapOf("file" to configFile?.path, "error" to why))
        exitProcess(2)
    }
    if (printConfig) {
        val masked = config.copy(
            token = config.token?.let { "<set>" }, adminToken = config.adminToken?.let { "<set>" },
            users = config.users.map { it.copy(token = "<set>") },
        )
        println(ServerConfig.json.encodeToString(ServerConfig.serializer(), masked))
        return
    }
    config.validate().takeIf { it.isNotEmpty() }?.let {
        log.error("config_invalid", mapOf("file" to configFile?.path, "errors" to it))
        exitProcess(2)
    }
    // T82: the log cap. With log.file the log goes to that file and rotates; the config errors above still went to stdout.
    val serverLog = config.log.file?.let { JsonLog(file = File(it), maxBytes = config.log.maxMb.toLong() shl 20, keep = config.log.keep) } ?: log
    // T92: the config holds tokens in plain text; say so when others can read it (a warning: a read-only
    // mount from the host is not ours to fix).
    if (configFile != null && ConfigPermissions.holdsTokens(config)) {
        ConfigPermissions.problems(configFile).takeIf { it.isNotEmpty() }?.let {
            serverLog.warn("config_permissions", mapOf("file" to configFile.path, "problems" to it))
        }
    }
    val server = try {
        Server(config, configFile, serverLog).also { it.start() }
    } catch (e: java.net.BindException) {
        serverLog.error("bind_failed", mapOf("bind" to config.bind, "port" to config.port, "error" to e.message))
        exitProcess(1)
    }
    Runtime.getRuntime().addShutdownHook(Thread({ server.stop("signal") }, "shutdown"))
    server.awaitStopped()
}

/** The file `--config` names in [args], if any (whether or not it exists). */
fun configArg(args: Array<String>): File? {
    val i = args.indexOfFirst { it == "--config" || it == "-c" }
    if (i >= 0) return args.getOrNull(i + 1)?.let { File(it) }
    return args.firstOrNull { it.startsWith("--config=") }?.let { File(it.removePrefix("--config=")) }
}

/** `--config <file>` and `--print-config`; the config file falls back as described on [main]. */
fun parseArgs(args: Array<String>, env: (String) -> String? = System::getenv, home: File? = Server.appHome()): Pair<File?, Boolean> {
    var config: File? = null
    var print = false
    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            "--config", "-c" -> config = File(args.getOrNull(++i) ?: throw IllegalArgumentException("--config needs a file"))
            "--print-config" -> print = true
            else -> if (a.startsWith("--config=")) config = File(a.removePrefix("--config=")) else throw IllegalArgumentException("unknown argument '$a'")
        }
        i++
    }
    if (config == null) config = env("DYSTOPO_SERVER_CONFIG")?.takeIf { it.isNotBlank() }?.let { File(it) }
    if (config == null) config = home?.let { File(it, "config/server.json") }?.takeIf { it.isFile }
    if (config != null && !config.isFile) throw IllegalArgumentException("config file ${config.path} not found")
    return config to print
}

/** One running server: the HTTP listener, its routes and its shutdown. */
class Server(private val config: ServerConfig, private val configFile: File?, private val log: JsonLog) {
    private val startedAt = System.currentTimeMillis()
    private val stopped = CountDownLatch(1)
    @Volatile private var stopping = false
    private lateinit var http: HttpServer
    private lateinit var executor: ExecutorService
    /** The filter in front of every route (T111: its request timer stops with the server). */
    var gate: Gate? = null
        private set
    lateinit var live: LiveTiles
        private set
    /** T82: `GET /metrics` (null when `metrics.enabled` is false). */
    var metrics: Metrics? = null
        private set

    /** T67: the sync users and tokens the gate checks (changed at run time by `/admin/users`). */
    val users: Users = config.usersRegistry()

    val cacheDir = File(config.cacheDir)
    val outDir = File(config.outDir)
    val glyphDir = config.glyphsDir?.let { File(it) } ?: File(cacheDir, "glyphs")
    val webPage: File = config.webPage?.let { File(it) }
        ?: listOfNotNull(appHome()?.let { File(it, "web/index.html") }, File("tools/demo/index.html")).firstOrNull { it.isFile }
        ?: File("web/index.html")

    fun start() {
        // Before anything makes a source: they take their cache directories from Caches.root.
        Caches.root = cacheDir
        cacheDir.mkdirs()
        outDir.mkdirs()
        SyncRoutes.dbOverride = config.syncDb?.let { File(it) } ?: File(outDir, "sync/peer.db")
        // T67: user replicas (<id>.db) and share links (shares.json) live next to the default replica.
        SyncRoutes.userDir = SyncRoutes.dbOverride!!.absoluteFile.parentFile
        SyncRoutes.publicUrl = config.publicUrl
        RelayRoutes.configure(config.relay.toRelay()) // T72: the encrypted sync relay
        SourceBudget.install(SourceBudget.ofMb(config.sources.maxRequestMb, config.sources.maxHourMb)) // T92: the readers' own downloads
        val (dems, osms) = LiveTiles.findPacks(emptyList(), outDir)
        val tilebuild = config.tilebuildHome?.let { TilebuildProcess(home = File(it)) } ?: TilebuildProcess()
        val extractsDir = when (config.extractsDir) { null -> File(cacheDir, Extracts.DIR_NAME); "" -> null; else -> File(config.extractsDir) }
        live = LiveTiles(
            dems, osms, cacheRoot = cacheDir, outDir = outDir,
            tileCacheRoot = config.cache.tileDir?.let { File(it) } ?: cacheDir, // T74
            caps = LiveTiles.CacheCaps(config.cache.liveMb, config.cache.openfreemapMb, config.cache.derivedMb),
            threads = config.liveThreads ?: Runtime.getRuntime().availableProcessors().coerceIn(4, 16),
            makeBuilds = { lt ->
                BuildRoutes(
                    lt, outDir,
                    overpass = OverpassSource(endpoint = config.overpass.url, maxAreaSqDeg = config.overpass.maxAreaSqDeg, timeoutSeconds = config.overpass.timeoutSeconds),
                    tilebuild = tilebuild,
                    maxTiles = config.build.maxTiles, maxSpanDegrees = config.build.maxSpanDegrees,
                    concurrentBuilds = config.build.concurrent, maxQueued = config.build.queue,
                    extracts = Extracts(
                        config.extracts.map { e -> Extracts.Configured(File(e.path), e.bbox?.let { BoundingBox(it[0], it[1], it[2], it[3]) }, e.name) },
                        extractsDir,
                    ),
                    downloads = config.extractDownloads.urls.takeIf { it.isNotEmpty() }?.let { ExtractDownloads(it, extractsDir, config.extractDownloads.maxMb * 1_048_576L, sha256 = config.extractDownloads.sha256) },
                )
            },
        )
        live.catalog.buildGraphs = config.buildGraphs // T202: before the first request, so a refresh obeys it too
        PieceRoutes.pieces(live).enabled = config.pieces // T582
        val token = config.effectiveToken()
        metrics = if (config.metrics.enabled) Metrics(cacheDir, outDir, config.metrics.diskScanMinutes) else null
        val gate = Gate(users, config.corsOrigins, log, config.logRequests, metrics, config.relay.maxBlobBytes.toLong(), config.http.maxRequestSeconds * 1000L)
        this.gate = gate
        val fallbackBase = config.publicUrl?.trimEnd('/') ?: "http://127.0.0.1:${config.port}"
        val base: (com.sun.net.httpserver.HttpExchange) -> String =
            if (config.publicUrl != null) { _ -> fallbackBase } else { ex -> LiveTiles.requestBase(ex, fallbackBase) }

        applyHttpLimits(config.http)
        http = HttpServer.create(InetSocketAddress(config.bind, config.port), 256)
        executor = Executors.newFixedThreadPool(config.threads) { r -> Thread(r, "http").apply { isDaemon = true } }
        http.executor = executor
        http.createContext("/", live.handler(glyphDir, webPage, base = base)).filters += gate
        http.createContext("/healthz") { ex ->
            val body = (JsonWriter.write(health()) + "\n").toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.responseHeaders.add("Cache-Control", "no-store")
            ex.sendResponseHeaders(if (stopping) 503 else 200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }.filters += gate
        metrics?.let { m ->
            http.createContext("/metrics") { ex ->
                val prom = ex.requestURI.rawQuery?.split('&')?.contains("format=prometheus") == true
                val body = if (prom) m.prometheus(prometheusExtra()).toByteArray() else (JsonWriter.write(m.json(metricsExtra())) + "\n").toByteArray()
                ex.responseHeaders.add("Content-Type", if (prom) "text/plain; version=0.0.4; charset=utf-8" else "application/json")
                ex.responseHeaders.add("Cache-Control", "no-store")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }.filters += gate
            m.start()
        }
        // T67: user administration (the gate lets only the admin token through).
        http.createContext("/admin") { ex -> UserAdmin.handle(ex, users, configFile) }.filters += gate
        http.start()

        val stale = live.pruneStaleDemCaches()
        live.pruneNorwayTiles() // T92: Norway tiles from before the T66 zero-cell rule, once per cache
        live.catalog.warm() // T202: after the hashes, the graph pass (buildGraphs)
        if (config.fetchGlyphs) Thread({ fetchGlyphs() }, "glyph-fetch").apply { isDaemon = true }.start()
        log.info(
            "started",
            linkedMapOf(
                "bind" to config.bind, "port" to config.port, "publicUrl" to config.publicUrl,
                "config" to configFile?.path, "cacheDir" to cacheDir.absolutePath, "outDir" to outDir.absolutePath,
                "glyphsDir" to glyphDir.path, "webPage" to webPage.path.takeIf { webPage.isFile },
                "syncDb" to SyncRoutes.dbOverride?.path,
                "demPacks" to dems.map { it.name }, "osmPacks" to osms.map { it.name },
                "token" to (token != null), "corsOrigins" to config.corsOrigins,
                "users" to users.all().size, "adminToken" to (users.adminToken != null),
                "tilebuild" to (tilebuild.unavailable() == null),
                "buildGraphs" to config.buildGraphs, // T202
                "pieces" to config.pieces, // T582
                "staleCachesDeleting" to stale.map { it.name },
            ),
        )
    }

    /** `GET /healthz`: 200 while serving, 503 once shutting down. */
    fun health(): Map<String, Any?> = linkedMapOf(
        "status" to if (stopping) "stopping" else "ok",
        "uptimeS" to (System.currentTimeMillis() - startedAt) / 1000,
        "packs" to (live.info()["demPacks"] as List<*>).size,
        "outDirWritable" to outDir.canWrite(),
        "cacheDirWritable" to cacheDir.canWrite(),
        "glyphs" to MapLibreStyle.FONTS.count { File(glyphDir, "$it/0-255.pbf").isFile },
        "errors" to live.stats()["errors"],
        // T58: the startup hash pass (cold, warming, ready); /catalog hashes on demand until it is ready.
        "catalog" to live.catalog.warmState(),
        // T67: configured sync users, replica files on disk, share links.
        "users" to users.all().size,
        // T92: /route* is behind the tokens while users are configured (the probe reads this).
        "routeGate" to users.ids().isNotEmpty(),
        "replicas" to SyncRoutes.replicaFiles().size,
        "shareLinks" to SyncRoutes.shares.count(),
    )

    /** T82: the server's own sections of `/metrics`: the log, live tiles, the relay, sync replicas, the catalog. */
    private fun metricsExtra(): Map<String, Any?> {
        val st = live.stats()
        return linkedMapOf(
            "status" to if (stopping) "stopping" else "ok",
            "log" to log.stats(),
            "live" to linkedMapOf(
                "errors" to st["errors"], "inflight" to st["inflight"],
                "liveDemRendered" to st["liveDemRendered"], "openfreemap" to st["openfreemap"],
            ),
            "relay" to RelayRoutes.relay.status(),
            "replicas" to SyncRoutes.replicaFiles().size,
            "shareLinks" to SyncRoutes.shares.count(),
            "catalog" to live.catalog.warmState(),
            "requestTimeouts" to gate?.requestTimeouts?.get(), // T111: bodies answered 408 at http.maxRequestSeconds
        )
    }

    private fun prometheusExtra(): Map<String, Number?> {
        val st = live.stats()
        val inflight = st["inflight"] as? Map<*, *> ?: emptyMap<String, Any?>()
        return linkedMapOf(
            "tile_errors_total" to st["errors"] as Number?,
            "live_dem_rendered_total" to st["liveDemRendered"] as Number?,
            "live_inflight_dem" to inflight["dem"] as Number?, "live_inflight_osm" to inflight["osm"] as Number?,
            "log_lines_total" to log.lines.get(), "log_bytes_total" to log.bytes.get(), "log_rotations_total" to log.rotations.get(),
            "log_write_errors_total" to log.writeErrors.get(),
            "request_timeouts_total" to gate?.requestTimeouts?.get(), // T111
            "sync_replicas" to SyncRoutes.replicaFiles().size,
            "stopping" to if (stopping) 1 else 0,
        )
    }

    /** Stops accepting requests, lets those in flight finish (up to the grace period), cancels builds. */
    fun stop(reason: String) = synchronized(this) {
        if (stopping) return
        stopping = true
        val started = System.nanoTime()
        log.info("stopping", mapOf("reason" to reason, "graceSeconds" to config.shutdownGraceSeconds))
        val grace = config.shutdownGraceSeconds
        val cancelled = live.cancelBuilds(grace * 1000L / 2)
        metrics?.stop()
        http.stop(maxOf(0, grace / 2))
        executor.shutdown()
        gate?.close()
        executor.awaitTermination(1, TimeUnit.SECONDS)
        log.info("stopped", mapOf("reason" to reason, "buildsCancelled" to cancelled, "ms" to (System.nanoTime() - started) / 1_000_000))
        log.close()
        stopped.countDown()
    }

    fun awaitStopped() = stopped.await()

    /** The port actually bound (differs from the config's when that is 0). */
    val port: Int get() = http.address.port

    /** Downloads the glyph ranges the style uses (as tools/android-push-pack.ps1 does) when missing. */
    private fun fetchGlyphs() {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build()
        var fetched = 0
        val failed = ArrayList<String>()
        for (font in MapLibreStyle.FONTS) for (range in GLYPH_RANGES) {
            val file = File(glyphDir, "$font/$range.pbf")
            if (file.isFile) continue
            val url = config.glyphsUrl.trimEnd('/') + "/" + URLEncoder.encode(font, StandardCharsets.UTF_8).replace("+", "%20") + "/$range.pbf"
            try {
                val r = client.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofByteArray())
                if (r.statusCode() != 200) throw IllegalStateException("HTTP ${r.statusCode()}")
                file.parentFile.mkdirs()
                val tmp = File(file.path + ".part")
                tmp.writeBytes(r.body())
                if (!tmp.renameTo(file)) tmp.delete()
                fetched++
            } catch (e: Exception) {
                failed += "$font/$range: ${e.message}"
            }
        }
        if (fetched > 0 || failed.isNotEmpty()) {
            val fields = mapOf("dir" to glyphDir.path, "fetched" to fetched, "failed" to failed)
            if (failed.isEmpty()) log.info("glyphs_fetched", fields) else log.warn("glyphs_fetched", fields)
        }
    }

    companion object {
        /**
         * T82: the JDK listener's limits are system properties read once, when the first listener is made: a
         * request must arrive within `maxReqTime` seconds, idle keep-alive connections close after
         * `idleInterval`, and `jdk.httpserver.maxConnections` caps open connections. A value already set
         * (`JAVA_OPTS=-Dsun.net.httpserver.maxReqTime=...`) wins. T111: the listener's request timer closes a
         * connection without an answer, so it runs [Gate.TIMEOUT_GRACE_S] after `http.maxRequestSeconds`: a body
         * still arriving at that limit gets the gate's 408 first, and the timer bounds slow headers.
         */
        fun applyHttpLimits(h: ServerConfig.HttpConfig) {
            fun set(k: String, v: Any) { if (System.getProperty(k) == null) System.setProperty(k, v.toString()) }
            set("sun.net.httpserver.maxReqTime", h.maxRequestSeconds + Gate.TIMEOUT_GRACE_S)
            set("sun.net.httpserver.idleInterval", h.idleSeconds)
            set("jdk.httpserver.maxConnections", h.maxConnections)
        }

        /** The ranges the style's text needs (Basic Latin, Latin-1, Latin Extended-A/B, punctuation). */
        val GLYPH_RANGES = listOf("0-255", "256-511", "8192-8447")

        /** The installed distribution's directory (the parent of `lib/`), when running from one. */
        fun appHome(): File? = runCatching {
            val jar = File(Server::class.java.protectionDomain.codeSource.location.toURI())
            jar.parentFile?.takeIf { it.name == "lib" }?.parentFile
        }.getOrNull()
    }
}
// T605: a comment for one CI run, taken back.
