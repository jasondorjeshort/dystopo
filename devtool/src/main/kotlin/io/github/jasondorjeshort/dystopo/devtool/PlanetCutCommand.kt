package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.groups.OptionGroup
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.Directory
import io.github.jasondorjeshort.dystopo.pmtiles.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.server.reportJson
import io.github.jasondorjeshort.dystopo.sources.elevation.SourceIo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.zip.GZIPInputStream

/**
 * T442 (ADR 0079, proposal 0079 part 3): what a cut of a region from a clustered PMTiles planet archive by byte ranges
 * would cost, read from the archive's **directories only**: the header and root in one request, then the leaf
 * directories over the shape, adjacent leaves in one request, at most [PlanetCut.MAX_PARALLEL] at once, with the app's
 * User-Agent. No tile data is ever read from the URL (the public planet file is usable only on the host's yes,
 * proposal 0079). Every request is appended to `--log` as one JSON line; fetched directories are kept in `--cache`, so
 * a re-run costs nothing.
 *
 * - `plan`: per zoom the tiles of the shape, those present, their distinct contents and bytes as stored; per cut (z0 to
 *   13, z0 to `--max-zoom`) the byte ranges after merging gaps of 0, 64 KiB and 1 MiB, the requests in blocks of 16 and
 *   64 MiB, and the size of a per-cell listing (ADR 0060 S2: 16 bytes a tile, a key and a 64-bit mask a cell).
 * - `diff`: two runs' directories over the shape at `--max-zoom`: the cells (8 by 8 tiles) in which a tile is present
 *   in one run only or its stored length differs. A lower bound of the cells whose content changed (a change that
 *   keeps the stored length is not seen).
 * - `pilot`: no network; tiles already kept by the devtool's OpenFreeMap cache (`<cache>/openfreemap/<run>/z/x/y.pbf`),
 *   compared between consecutive runs where both hold a tile: decoded bytes, then the features with and without their
 *   ids (the order of features left out).
 *
 * The shape is `--poly` (an Osmosis .poly, as Geofabrik publishes for each extract) or `--ring` as `area-plan` takes
 * it; its tiles are `TileCover.of` with `--margin` (0 by default), the rule `area-plan` and the phone's areas use.
 */
class PlanetCutCommand : CliktCommand(name = "planet-cut") {
    override fun help(context: Context) =
        "T442: a region cut from a clustered PMTiles planet archive, planned from its directories only (plan, diff, pilot)."

    init {
        subcommands(PlanetCutPlanCommand(), PlanetCutDiffCommand(), PlanetCutPilotCommand())
    }

    override fun run() = Unit
}

class ShapeOptions : OptionGroup("Shape") {
    val poly by option("--poly", help = "an Osmosis .poly file (rings; a ring named !... is a hole)").file(mustExist = true)
    val rings by option("--ring", help = "a ring as lat,lon;lat,lon;lat,lon (repeat for holes and parts)").multiple()
    val buffer by option("--buffer", help = "the polygon's buffer in metres").double().default(0.0)
    val margin by option("--margin", help = "tiles of margin at every zoom").int().default(0)

    fun area(minZoom: Int, maxZoom: Int): AreaOfInterest {
        val all = rings + (poly?.let { PlanetCut.polyRings(it.readText()) } ?: emptyList())
        if (all.isEmpty()) throw UsageError("give --poly <file> or --ring lat,lon;lat,lon;lat,lon")
        return try {
            AreaOfInterest.fromQuery(mapOf("ring" to all.joinToString("|"), "bufferM" to buffer.toString(),
                "minZoom" to minZoom.toString(), "maxZoom" to maxZoom.toString()))
        } catch (e: IllegalArgumentException) {
            throw UsageError(e.message ?: "bad shape")
        }
    }

    fun tiles(minZoom: Int, maxZoom: Int): Map<Int, TileSet> {
        val a = area(minZoom, maxZoom)
        return (minZoom..maxZoom).associateWith { TileCover.of(a, it, margin) }
    }
}

private fun printReport(cmd: CliktCommand, report: Map<String, Any?>) =
    cmd.echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))

class PlanetCutPlanCommand : CliktCommand(name = "plan") {
    override fun help(context: Context) = "The cut's tiles, bytes, byte ranges, requests and listing size, from the directories."
    private val url by option("--url", help = "the archive (https)").required()
    private val shape by ShapeOptions()
    private val maxZoom by option("--max-zoom").int().default(14)
    private val cache by option("--cache", help = "kept directory ranges").file().default(File("out/planet-cut/cache"))
    private val log by option("--log", help = "one JSON line per request").file().default(File("out/planet-cut/requests.jsonl"))

    override fun run() {
        val sets = shape.tiles(0, maxZoom)
        val arc = PlanetArchive(HttpRangeReader(url, cache, log))
        val report = PlanetCut.plan(arc, sets, listOf(13, maxZoom).filter { it <= maxZoom }.distinct())
        printReport(this, linkedMapOf<String, Any?>("url" to url) + report)
    }
}

class PlanetCutDiffCommand : CliktCommand(name = "diff") {
    override fun help(context: Context) = "Cells whose tiles' presence or stored length differ between two runs, from the directories."
    private val urlA by option("--url-a", help = "the older run").required()
    private val urlB by option("--url-b", help = "the newer run").required()
    private val shape by ShapeOptions()
    private val zoom by option("--zoom").int().default(14)
    private val cache by option("--cache").file().default(File("out/planet-cut/cache"))
    private val log by option("--log").file().default(File("out/planet-cut/requests.jsonl"))

    override fun run() {
        val set = shape.tiles(zoom, zoom).getValue(zoom)
        val a = PlanetArchive(HttpRangeReader(urlA, cache, log))
        val b = PlanetArchive(HttpRangeReader(urlB, cache, log))
        printReport(this, linkedMapOf<String, Any?>("runs" to listOf(urlA, urlB)) + PlanetCut.directoryDiff(a, b, set))
    }
}

class PlanetCutPilotCommand : CliktCommand(name = "pilot") {
    override fun help(context: Context) = "Decoded tiles of consecutive runs in the OpenFreeMap cache compared (no network)."
    private val dir by option("--dir", help = "the cache's openfreemap folder").file().default(File(SourceIo.dir("openfreemap")))
    private val shape by ShapeOptions()
    private val maxZoom by option("--max-zoom").int().default(14)

    override fun run() {
        val sets = if (shape.poly != null || shape.rings.isNotEmpty()) shape.tiles(0, maxZoom) else null
        printReport(this, PlanetCut.pilot(dir, sets))
    }
}

/** Reads [length] bytes at [start] of one archive; [cached] and [keep] let a reader skip what it read before. */
interface RangeReader {
    fun read(start: Long, length: Int, purpose: String): ByteArray
    fun cached(start: Long, length: Int): ByteArray? = null
    fun keep(start: Long, bytes: ByteArray) {}
}

/** Range GETs with the app's User-Agent, at most [PlanetCut.MAX_PARALLEL] in flight, kept in [cache], logged to [log]. */
class HttpRangeReader(private val url: String, private val cache: File, private val log: File) : RangeReader {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build()
    private val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private fun file(start: Long, length: Int) = File(cache, "$key-$start-$length.bin")

    override fun cached(start: Long, length: Int): ByteArray? = file(start, length).takeIf { it.isFile }?.readBytes()

    override fun keep(start: Long, bytes: ByteArray) {
        cache.mkdirs()
        file(start, bytes.size).writeBytes(bytes)
    }

    override fun read(start: Long, length: Int, purpose: String): ByteArray {
        cached(start, length)?.let { return it }
        gate.acquire()
        try {
            val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMinutes(2))
                .header("User-Agent", USER_AGENT).header("Range", "bytes=$start-${start + length - 1}").GET().build()
            val t0 = System.nanoTime()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray())
            val seconds = (System.nanoTime() - t0) / 1e9
            val body = resp.body()
            if (resp.statusCode() != 206 || body.size != length) {
                throw IOException("asked $length bytes at $start of $url, got ${body.size} (HTTP ${resp.statusCode()})")
            }
            synchronized(LOG_LOCK) {
                log.absoluteFile.parentFile?.mkdirs()
                log.appendText(MiniJson.encode(linkedMapOf("host" to URI(url).host, "purpose" to purpose, "start" to start,
                    "bytes" to body.size, "status" to resp.statusCode(), "totalS" to Math.round(seconds * 1e4) / 1e4,
                    "at" to Instant.now().toString())) + "\n")
            }
            keep(start, body)
            return body
        } finally {
            gate.release()
        }
    }

    companion object {
        /** The app's identifying User-Agent, as the live tile path sends it (`LiveTiles`). */
        const val USER_AGENT = "dystopo-devtool/0.1 (+https://github.com/jasondorjeshort/dystopo)"
        private val gate = Semaphore(PlanetCut.MAX_PARALLEL)
        private val LOG_LOCK = Any()
    }
}

/** A PMTiles v3 archive read through [reader]: its header, root and the leaf directories a lookup needs. */
class PlanetArchive(private val reader: RangeReader) {
    val header: PmtilesHeader
    private val root: List<Entry>
    private val leaves = HashMap<Pair<Long, Int>, List<Entry>>()
    private val wanted = HashSet<Pair<Long, Int>>()

    init {
        val head = reader.read(0, PlanetCut.HEAD_BYTES, "header+root")
        header = PmtilesHeader.decode(head)
        val ro = header.rootDirectoryOffset
        val rl = header.rootDirectoryLength.toInt()
        val raw = if (ro + rl <= head.size) head.copyOfRange(ro.toInt(), (ro + rl).toInt()) else reader.read(ro, rl, "root")
        root = Directory.decode(inflate(raw))
    }

    private fun inflate(b: ByteArray) = if (header.internalCompression == Compression.GZIP) GZIPInputStream(b.inputStream()).readBytes() else b

    /** Requests and bytes a cold reader spends on the directories of every lookup so far. */
    fun directoryCost(): Pair<Int, Long> {
        val runs = PlanetCut.merge(wanted.map { it.first to it.first + it.second }, 0)
        return 1 + runs.size to PlanetCut.HEAD_BYTES + runs.sumOf { it.second - it.first }
    }

    /** Tile id -> (offset in the tile data section, stored length) for the ids present. */
    fun lookup(ids: Collection<Long>): Map<Long, Pair<Long, Int>> {
        val rootIds = LongArray(root.size) { root[it].tileId }
        val need = LinkedHashMap<Pair<Long, Int>, MutableList<Long>>()
        val out = HashMap<Long, Pair<Long, Int>>()
        for (t in ids.sorted()) {
            val i = PlanetCut.floorIndex(rootIds, t)
            if (i < 0) continue
            val e = root[i]
            if (e.isLeaf) need.getOrPut(e.offset to e.length) { ArrayList() }.add(t)
            else if (t < e.tileId + e.runLength) out[t] = e.offset to e.length
        }
        loadLeaves(need.keys)
        for ((k, ts) in need) {
            val entries = leaves.getValue(k)
            val lids = LongArray(entries.size) { entries[it].tileId }
            for (t in ts) {
                val i = PlanetCut.floorIndex(lids, t)
                if (i < 0) continue
                val e = entries[i]
                check(!e.isLeaf) { "a third directory level is not read" }
                if (t < e.tileId + e.runLength) out[t] = e.offset to e.length
            }
        }
        return out
    }

    private fun loadLeaves(keys: Collection<Pair<Long, Int>>) {
        wanted += keys
        val base = header.leafDirectoriesOffset
        val missing = ArrayList<Pair<Long, Int>>()
        for (k in keys.filter { it !in leaves }.sortedBy { it.first }) {
            val kept = reader.cached(base + k.first, k.second)
            if (kept != null) leaves[k] = Directory.decode(inflate(kept)) else missing += k
        }
        val runs = ArrayList<MutableList<Pair<Long, Int>>>()
        for (k in missing) {
            val last = runs.lastOrNull()?.last()
            if (last != null && last.first + last.second == k.first) runs.last() += k else runs += mutableListOf(k)
        }
        if (runs.isEmpty()) return
        val pool = Executors.newFixedThreadPool(PlanetCut.MAX_PARALLEL)
        try {
            val futures = runs.map { run ->
                pool.submit<List<Pair<Pair<Long, Int>, ByteArray>>> {
                    val start = run.first().first
                    val end = run.last().first + run.last().second
                    val body = reader.read(base + start, (end - start).toInt(), "leaf directories")
                    run.map { k -> k to body.copyOfRange((k.first - start).toInt(), (k.first - start + k.second).toInt()) }
                }
            }
            for (f in futures) for ((k, part) in f.get()) {
                reader.keep(base + k.first, part)
                leaves[k] = Directory.decode(inflate(part))
            }
        } finally {
            pool.shutdown()
        }
    }
}

object PlanetCut {
    /** OpenFreeMap's published limit on parallel requests (ADR 0060). */
    const val MAX_PARALLEL = 4

    /** The first read: the 127-byte header and, in a planet archive, the whole root directory. */
    const val HEAD_BYTES = 16384

    /** ADR 0060's vector cell: 8 by 8 tiles. */
    const val CELL_SHIFT = 3

    fun floorIndex(sorted: LongArray, v: Long): Int {
        var lo = 0
        var hi = sorted.size - 1
        var best = -1
        while (lo <= hi) {
            val m = (lo + hi) ushr 1
            if (sorted[m] <= v) {
                best = m
                lo = m + 1
            } else hi = m - 1
        }
        return best
    }

    /** (start, end) byte intervals merged where the gap between them is at most [gap]. */
    fun merge(intervals: Collection<Pair<Long, Long>>, gap: Long): List<Pair<Long, Long>> {
        val out = ArrayList<LongArray>()
        for ((s, e) in intervals.distinct().sortedWith(compareBy({ it.first }, { it.second }))) {
            val last = out.lastOrNull()
            if (last != null && s <= last[1] + gap) last[1] = maxOf(last[1], e) else out += longArrayOf(s, e)
        }
        return out.map { it[0] to it[1] }
    }

    /** Requests when each merged range is fetched in pieces of at most [block] bytes. */
    fun requestsInBlocks(merged: List<Pair<Long, Long>>, block: Long): Long =
        merged.sumOf { (s, e) -> maxOf(1L, (e - s + block - 1) / block) }

    /** Tile id -> (z, x, y) for every tile of [sets]. */
    fun ids(sets: Map<Int, TileSet>): Map<Long, Triple<Int, Int, Int>> {
        val out = HashMap<Long, Triple<Int, Int, Int>>()
        for ((z, s) in sets) s.forEachRow { y, x0, x1 -> for (x in x0..x1) out[TileIds.fromZxy(z, x, y)] = Triple(z, x, y) }
        return out
    }

    fun plan(arc: PlanetArchive, sets: Map<Int, TileSet>, tops: List<Int>): Map<String, Any?> {
        val ids = ids(sets)
        val found = arc.lookup(ids.keys)
        val h = arc.header
        val perZoom = linkedMapOf<String, Any?>()
        for (z in sets.keys.sorted()) {
            val present = ids.filter { it.value.first == z && it.key in found }.keys.map { found.getValue(it) }
            val uniq = present.toSet()
            perZoom["$z"] = linkedMapOf("tilesInShape" to sets.getValue(z).size, "tilesPresent" to present.size,
                "distinctContents" to uniq.size, "bytes" to uniq.sumOf { it.second.toLong() })
        }
        val cuts = linkedMapOf<String, Any?>()
        val listing = linkedMapOf<String, Any?>()
        for (top in tops) {
            val iv = ids.filter { it.value.first <= top && it.key in found }.keys
                .map { found.getValue(it) }.map { (o, l) -> h.tileDataOffset + o to h.tileDataOffset + o + l }
            val uniq = iv.toSet()
            // bytesEveryTile counts a shared content once per tile, as a per-tile server sends it.
            val cut = linkedMapOf<String, Any?>("tiles" to iv.size, "distinctContents" to uniq.size,
                "bytes" to uniq.sumOf { it.second - it.first }, "bytesEveryTile" to iv.sumOf { it.second - it.first })
            for ((name, gap) in listOf("gap0" to 0L, "gap64KiB" to 65536L, "gap1MiB" to (1L shl 20))) {
                val m = merge(uniq, gap)
                cut[name] = linkedMapOf("ranges" to m.size, "bytesFetched" to m.sumOf { it.second - it.first },
                    "requestsInBlocksOf16MiB" to requestsInBlocks(m, 16L shl 20),
                    "requestsInBlocksOf64MiB" to requestsInBlocks(m, 64L shl 20))
            }
            cuts["z0-$top"] = cut
            val cells = HashMap<Pair<Int, Int>, Int>()
            for ((t, zxy) in ids) if (zxy.first == top && t in found) cells.merge((zxy.second shr CELL_SHIFT) to (zxy.third shr CELL_SHIFT), 1, Int::plus)
            val n = cells.values.sum().toLong()
            listing["z$top"] = linkedMapOf("cells" to cells.size, "tiles" to n, "bytesHashes" to n * 16,
                "bytesWithKeysAndMasks" to n * 16 + cells.size * 16L)
        }
        val (dirRequests, dirBytes) = arc.directoryCost()
        return linkedMapOf("header" to linkedMapOf("addressedTiles" to h.addressedTiles, "tileEntries" to h.tileEntries,
            "tileContents" to h.tileContents, "clustered" to h.clustered, "tileCompression" to h.tileCompression.label,
            "leafDirectoriesLength" to h.leafDirectoriesLength, "tileDataLength" to h.tileDataLength),
            "perZoom" to perZoom, "cuts" to cuts, "listing" to listing,
            "directoryRequests" to dirRequests, "directoryBytes" to dirBytes)
    }

    fun directoryDiff(a: PlanetArchive, b: PlanetArchive, set: TileSet): Map<String, Any?> {
        val ids = ids(mapOf(set.z to set))
        val fa = a.lookup(ids.keys)
        val fb = b.lookup(ids.keys)
        val cells = HashMap<Pair<Int, Int>, BooleanArray>() // [any tile present, any differs]
        var present = 0
        var changed = 0
        for ((t, zxy) in ids) {
            val c = cells.getOrPut((zxy.second shr CELL_SHIFT) to (zxy.third shr CELL_SHIFT)) { BooleanArray(2) }
            val pa = fa[t]
            val pb = fb[t]
            if (pa == null && pb == null) continue
            present++
            c[0] = true
            if (pa == null || pb == null || pa.second != pb.second) {
                changed++
                c[1] = true
            }
        }
        val withTiles = cells.values.count { it[0] }
        val differ = cells.values.count { it[1] }
        return linkedMapOf("zoom" to set.z, "cellsInShape" to cells.size, "cellsWithTiles" to withTiles,
            "cellsLengthOrPresenceDiffers" to differ, "cellShare" to Math.round(differ * 1e4 / maxOf(1, withTiles)) / 1e4,
            "tilesPresentEitherRun" to present, "tilesLengthOrPresenceDiffers" to changed,
            "tileShare" to Math.round(changed * 1e4 / maxOf(1, present)) / 1e4,
            "directoryCost" to listOf(a.directoryCost().toList(), b.directoryCost().toList()))
    }

    // ------------------------------------------------------------------------------------------ the pilot

    /** Consecutive runs under [dir] compared tile by tile where both hold a tile (inside [sets] when given). */
    fun pilot(dir: File, sets: Map<Int, TileSet>?): Map<String, Any?> {
        val runs = dir.listFiles { f -> f.isDirectory }.orEmpty().map { it.name }.sorted()
        val pairs = runs.zipWithNext().map { (ra, rb) ->
            val perZoom = sortedMapOf<Int, IntArray>() // compared, decodedBytesDiffer, idsOnly, featuresDiffer
            val cells = HashMap<Pair<Int, Int>, IntArray>() // z14: compared, any differ by bytes, by features
            val za = File(dir, ra)
            for (zd in za.listFiles { f -> f.isDirectory }.orEmpty()) {
                val z = zd.name.toIntOrNull() ?: continue
                for (xd in zd.listFiles { f -> f.isDirectory }.orEmpty()) {
                    val x = xd.name.toIntOrNull() ?: continue
                    for (f in xd.listFiles { f -> f.name.endsWith(".pbf") }.orEmpty()) {
                        val y = f.name.removeSuffix(".pbf").toIntOrNull() ?: continue
                        if (sets != null && sets[z]?.contains(x, y) != true) continue
                        val g = File(dir, "$rb/$z/$x/${f.name}")
                        if (!g.isFile) continue
                        val k = compare(plain(f.readBytes()), plain(g.readBytes()))
                        val row = perZoom.getOrPut(z) { IntArray(4) }
                        row[0]++
                        if (k >= 1) row[1]++
                        if (k == 1) row[2]++
                        if (k == 2) row[3]++
                        if (z == 14) {
                            val c = cells.getOrPut((x shr CELL_SHIFT) to (y shr CELL_SHIFT)) { IntArray(3) }
                            c[0]++
                            if (k >= 1) c[1]++
                            if (k == 2) c[2]++
                        }
                    }
                }
            }
            val full = cells.values.filter { it[0] == 64 }
            linkedMapOf("runs" to listOf(ra, rb),
                "perZoom" to perZoom.mapKeys { "${it.key}" }.mapValues { (_, r) ->
                    linkedMapOf("tilesInBoth" to r[0], "decodedBytesDiffer" to r[1], "idsOnly" to r[2], "featuresDiffer" to r[3])
                },
                "z14CellsWithAnyTileInBoth" to cells.size,
                "z14CellsAnyComparedTileDiffersByBytes" to cells.values.count { it[1] > 0 },
                "z14CellsAnyComparedTileDiffersByFeatures" to cells.values.count { it[2] > 0 },
                "z14CellsComplete" to full.size, "z14CompleteCellsDifferByBytes" to full.count { it[1] > 0 },
                "z14CompleteCellsDifferByFeatures" to full.count { it[2] > 0 })
        }
        return linkedMapOf("dir" to dir.name, "runs" to runs, "pairs" to pairs,
            "method" to "per tile: 0 decoded bytes equal; 1 bytes differ, features equal without ids; 2 features differ")
    }

    private fun plain(b: ByteArray) =
        if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) GZIPInputStream(b.inputStream()).readBytes() else b

    /** 0: equal bytes; 1: the same features (order and ids left out); 2: features differ. */
    fun compare(a: ByteArray, b: ByteArray): Int = when {
        a.contentEquals(b) -> 0
        features(a, false) == features(b, false) -> 1
        else -> 2
    }

    /** A decoded MVT as a sorted list of its features (layer, type, geometry, tags as key and value bytes, the id if asked). */
    fun features(tile: ByteArray, withIds: Boolean): List<String> {
        val out = ArrayList<String>()
        for ((num, v) in fields(tile)) {
            if (num != 3 || v !is ByteArray) continue
            var name = ""
            val keys = ArrayList<ByteArray>()
            val values = ArrayList<ByteArray>()
            val feats = ArrayList<ByteArray>()
            for ((n, lv) in fields(v)) when {
                n == 1 && lv is ByteArray -> name = lv.decodeToString()
                n == 2 && lv is ByteArray -> feats += lv
                n == 3 && lv is ByteArray -> keys += lv
                n == 4 && lv is ByteArray -> values += lv
            }
            for (fb in feats) {
                var id = ""
                var type = 0L
                var geom = ""
                var tags = emptyList<String>()
                for ((n, fv) in fields(fb)) when (n) {
                    1 -> id = fv.toString()
                    2 -> {
                        val t = varints(fv as ByteArray)
                        tags = (t.indices step 2).map { i -> hex(keys[t[i].toInt()]) + "=" + hex(values[t[i + 1].toInt()]) }.sorted()
                    }
                    3 -> type = fv as Long
                    4 -> geom = hex(fv as ByteArray)
                }
                out += listOf(name, type.toString(), geom, tags.joinToString(","), if (withIds) id else "").joinToString("|")
            }
        }
        return out.sorted()
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun varint(b: ByteArray, pos: IntArray): Long {
        var shift = 0
        var out = 0L
        while (true) {
            val c = b[pos[0]++].toInt() and 0xff
            out = out or ((c and 0x7f).toLong() shl shift)
            if (c < 0x80) return out
            shift += 7
        }
    }

    private fun varints(b: ByteArray): List<Long> {
        val pos = intArrayOf(0)
        val out = ArrayList<Long>()
        while (pos[0] < b.size) out += varint(b, pos)
        return out
    }

    /** Top-level protobuf fields: (number, Long for varints, ByteArray otherwise). */
    fun fields(b: ByteArray): List<Pair<Int, Any>> {
        val pos = intArrayOf(0)
        val out = ArrayList<Pair<Int, Any>>()
        while (pos[0] < b.size) {
            val key = varint(b, pos)
            val num = (key ushr 3).toInt()
            out += num to when ((key and 7).toInt()) {
                0 -> varint(b, pos)
                2 -> {
                    val n = varint(b, pos).toInt()
                    b.copyOfRange(pos[0], pos[0] + n).also { pos[0] += n }
                }
                1 -> b.copyOfRange(pos[0], pos[0] + 8).also { pos[0] += 8 }
                5 -> b.copyOfRange(pos[0], pos[0] + 4).also { pos[0] += 4 }
                else -> throw IllegalArgumentException("protobuf wire type ${key and 7}")
            }
        }
        return out
    }

    /** An Osmosis .poly file's rings as `area-plan` takes them: `lat,lon;lat,lon;...`. */
    fun polyRings(text: String): List<String> {
        val lines = text.lines().map { it.trim() }
        val out = ArrayList<String>()
        var i = 1
        while (i < lines.size) {
            val name = lines[i++]
            if (name == "END" || name.isEmpty()) continue
            val pts = ArrayList<String>()
            while (i < lines.size && lines[i] != "END") {
                val p = lines[i++].split(Regex("\\s+"))
                pts += "${p[1].toDouble()},${p[0].toDouble()}"
            }
            i++
            out += pts.joinToString(";")
        }
        return out
    }
}
