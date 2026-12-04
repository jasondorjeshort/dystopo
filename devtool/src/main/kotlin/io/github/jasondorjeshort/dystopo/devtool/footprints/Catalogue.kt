package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/**
 * T446: one provider's catalogue as a footprint reader (ADR 0079 item 8). [fetch] is the only code that reads the
 * provider, and it makes exactly the catalogue reads the reader names (`footprints --refresh`); [build] turns the kept
 * responses into tile rows offline (`--check`, `--write`), so a check never touches the network.
 *
 * T446c adds readers here: an id, the catalogue URL its header names, a fetch, a build, and the public areas whose
 * tiles are known to hold data on the source's edge ([edges]).
 */
interface FootprintReader {
    /** The mask's id: the registry product's `footprint` and the file `footprints/<id>.txt`. */
    val id: String

    /** The URL the mask's header names (the first catalogue read). */
    val catalogue: String

    /** Public areas (`areas.json`) and whether the mask must hold them (true: the box's corners and centre) or not (false: its centre). */
    val edges: List<Pair<String, Boolean>>

    /** Reads the catalogue through [http]; returns each response (its URL and body) in the order read. */
    fun fetch(http: CatalogueHttp): List<Pair<String, ByteArray>>

    /** The mask at [z] from the responses [fetch] kept, with the geometry it came from and the reader's counters. */
    fun build(parts: List<ByteArray>, z: Int): Built
}

/** A reader's result: the mask, its [truth] for the overstatement, and counters for the report. */
class Built(val tiles: TileSet, val truth: Truth, val counts: Map<String, Any?>)

/** The catalogue reads of `--refresh`: one GET at a time with the app's User-Agent, counted per host. */
interface CatalogueHttp {
    fun get(url: String): ByteArray
}

/**
 * [CatalogueHttp] over the JDK client: sequential (synchronized), the devtool's identifying User-Agent, redirects followed,
 * a non-200 answer an error. [log] holds one entry per request (host, url, status, bytes, seconds).
 */
class CountingHttp(private val userAgent: String) : CatalogueHttp {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build()
    val log = ArrayList<Map<String, Any?>>()

    @Synchronized
    override fun get(url: String): ByteArray {
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMinutes(2)).header("User-Agent", userAgent).GET().build()
        val t0 = System.nanoTime()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray())
        val body = resp.body()
        log += linkedMapOf(
            "host" to URI(url).host, "url" to url, "status" to resp.statusCode(), "bytes" to body.size,
            "contentType" to resp.headers().firstValue("content-type").orElse(null),
            "seconds" to Math.round((System.nanoTime() - t0) / 1e6) / 1e3,
        )
        if (resp.statusCode() != 200) throw IOException("GET $url: HTTP ${resp.statusCode()}")
        return body
    }
}

/**
 * The catalogue snapshot `--check` reads: `<cache>/footprints/<id>/`, the responses as `part-<n>.bin` and `snapshot.json`
 * (`source`, `fetchedAt` as an ISO instant, `parts` with each `url`, `file`, `bytes`). [built] is the UTC date of the read,
 * the date the mask's header carries, so a rebuild from the same snapshot writes the same file.
 */
class Snapshot(val dir: File, val source: String, val fetchedAt: String, val urls: List<String>, val files: List<String>) {
    val built: String get() = fetchedAt.take(10)

    fun parts(): List<ByteArray> = files.map { File(dir, it).readBytes() }

    val bytes: Long get() = files.sumOf { File(dir, it).length() }

    companion object {
        fun dir(cacheRoot: File, id: String) = File(cacheRoot, "footprints/$id")

        fun read(cacheRoot: File, id: String): Snapshot? {
            val d = dir(cacheRoot, id)
            val meta = File(d, "snapshot.json").takeIf { it.isFile } ?: return null
            val m = MiniJson.parseObject(meta.readText())
            val parts = (m["parts"] as List<*>).map { it as Map<*, *> }
            return Snapshot(d, m["source"] as String, m["fetchedAt"] as String, parts.map { it["url"] as String }, parts.map { it["file"] as String })
        }

        /** Replaces the snapshot of [id] with [responses], read at [at]. */
        fun write(cacheRoot: File, id: String, responses: List<Pair<String, ByteArray>>, at: Instant): Snapshot {
            val d = dir(cacheRoot, id)
            d.mkdirs()
            d.listFiles()?.filter { it.name.startsWith("part-") }?.forEach { it.delete() }
            val files = responses.mapIndexed { i, (_, body) -> "part-${i + 1}.bin".also { File(d, it).writeBytes(body) } }
            val meta = linkedMapOf(
                "source" to id, "fetchedAt" to at.toString(),
                "parts" to responses.mapIndexed { i, (url, body) -> linkedMapOf("url" to url, "file" to files[i], "bytes" to body.size) },
            )
            File(d, "snapshot.json").writeText(MiniJson.encode(meta) + "\n")
            return Snapshot(d, id, at.toString(), responses.map { it.first }, files)
        }
    }
}
