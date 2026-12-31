package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.packs.PackSource
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T450 (ADR 0060, RFC 9110 §13.1.5): a pack's resume sends only a strong validator in `If-Range`, never a weak tag; with no
 * strong validator it resumes only where a catalog SHA-256 checks the result, else it starts over; a 200 to a ranged request
 * rewrites the file. Each case runs [PackDownloader.fetch] against a local server that evaluates `If-Range` as the RFC says,
 * from a part file left as a kill leaves it (the job's saved state: total and the first response's validators).
 */
class PackDownloadResumeTest {
    private val dir = Files.createTempDirectory("pack-resume").toFile()

    @AfterTest
    fun cleanup() {
        server?.close()
        dir.deleteRecursively()
    }

    /** A one-tile PMTiles archive whose tile is [seed]'s pattern; two seeds give two archives of one size and other bytes. */
    private fun archive(seed: Int): ByteArray {
        val w = PmtilesWriter(TileType.PNG)
        w.addTile(10, 164, 357, ByteArray(200_000) { ((it * seed) % 251).toByte() })
        val out = ByteArrayOutputStream()
        w.finish(ByteSink { out.write(it) })
        return out.toByteArray()
    }

    private val a = archive(7)
    private val b = archive(11)

    // --- the server ---

    /** What the host serves now: its bytes and the validators it sends (null: header absent). */
    private class Representation(val bytes: ByteArray, val etag: String?, val lastModified: String?, val date: String?)

    private class Request(val range: String?, val ifRange: String?)

    private var server: ServerSocket? = null
    @Volatile private var current: Representation? = null
    private val requests = Collections.synchronizedList(ArrayList<Request>())

    /** A plain-socket HTTP/1.1 server (one request a connection) evaluating `Range` and `If-Range` per RFC 9110 §14.2 and §13.1.5. */
    private fun serve(): String {
        val s = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        server = s
        Thread {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                c.use { sock ->
                    val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    input.readLine() ?: return@use
                    val headers = HashMap<String, String>()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
                    }
                    val range = headers["range"]
                    val ifRange = headers["if-range"]
                    requests += Request(range, ifRange)
                    val r = current!!
                    // §13.1.5: an entity tag matches by strong comparison (a weak tag never does); a date by exact match.
                    val ifRangeTrue = ifRange == null || when {
                        ifRange.startsWith("W/") || ifRange.startsWith("\"") ->
                            !ifRange.startsWith("W/") && r.etag != null && !r.etag.startsWith("W/") && ifRange == r.etag
                        else -> ifRange == r.lastModified
                    }
                    val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull()
                    val common = buildString {
                        r.etag?.let { append("ETag: $it\r\n") }
                        r.lastModified?.let { append("Last-Modified: $it\r\n") }
                        r.date?.let { append("Date: $it\r\n") }
                        append("Connection: close\r\n")
                    }
                    val out = sock.getOutputStream()
                    when {
                        from != null && ifRangeTrue && from >= r.bytes.size ->
                            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */${r.bytes.size}\r\nContent-Length: 0\r\n$common\r\n".toByteArray())
                        from != null && ifRangeTrue -> {
                            val n = r.bytes.size - from.toInt()
                            out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-${r.bytes.size - 1}/${r.bytes.size}\r\nContent-Length: $n\r\n$common\r\n".toByteArray())
                            out.write(r.bytes, from.toInt(), n)
                        }
                        else -> {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${r.bytes.size}\r\n$common\r\n".toByteArray())
                            out.write(r.bytes)
                        }
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
        return "http://127.0.0.1:${s.localPort}/t-dem.pmtiles"
    }

    // --- the downloader ---

    /**
     * The downloader under test. [PackDownloader.fetch] never touches its [PackManager] (made by the app only, from a live
     * [io.github.jasondorjeshort.dystopo.app.DystopoApp]), so an uninitialised instance stands in for it.
     */
    private fun downloader(): PackDownloader {
        val type = Class.forName("sun.misc.Unsafe")
        val unsafe = type.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val manager = type.getMethod("allocateInstance", Class::class.java).invoke(unsafe, PackManager::class.java) as PackManager
        return PackDownloader(manager, dir).apply { freeOverride = Long.MAX_VALUE / 4 }
    }

    private val lastModified = "Tue, 01 Dec 2026 10:00:00 GMT"
    private val dateLater = "Thu, 03 Dec 2026 12:00:00 GMT"
    private val cut = 70_000

    /**
     * Fetches the DEM file of a job whose part file holds the first [have] bytes of [first], saved with the validators
     * [first] was served with, while the host serves [now]; [sha256] is the catalog's hash, if any. Returns the file job.
     */
    private fun resume(first: Representation, now: Representation, have: Int = cut, sha256: String? = null): PackDownloader.FileJob {
        val url = serve()
        current = now
        val d = downloader()
        val job = d.Job(PackSource("t", url, url.replace("-dem", "-outdoors")), createdAt = 0L)
        val f = job.files.first { it.role == io.github.jasondorjeshort.dystopo.packs.PackRole.DEM }
        f.part.writeBytes(first.bytes.copyOf(have))
        f.total = first.bytes.size.toLong()
        f.etag = first.etag
        f.lastModified = first.lastModified
        f.date = first.date
        f.expectSha256 = sha256
        f.expectBytes = sha256?.let { first.bytes.size.toLong() }
        d.fetch(job, f)
        return f
    }

    private fun sha(bytes: ByteArray) = io.github.jasondorjeshort.dystopo.packs.Sha256.toHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun noWeakTagSent() = assertTrue(requests.none { it.ifRange?.startsWith("W/") == true }, "a weak tag was sent in If-Range")

    // --- the cases ---

    @Test
    fun aStrongTagIsSentAsItCameAndTheResumeAppends() {
        val r = Representation(a, "\"a1\"", lastModified, dateLater)
        val f = resume(r, r)
        assertEquals(1, requests.size)
        assertEquals("bytes=$cut-", requests[0].range)
        assertEquals("\"a1\"", requests[0].ifRange)
        assertEquals(listOf(cut.toLong()), f.resumedFrom)
        assertContentEquals(a, f.target.readBytes())
    }

    @Test
    fun aWeakTagIsNeverSentTheStrongDateIsAndTheResumeAppends() {
        val r = Representation(a, "W/\"a1\"", lastModified, dateLater)
        val f = resume(r, r)
        noWeakTagSent()
        assertEquals(1, requests.size)
        assertEquals("bytes=$cut-", requests[0].range)
        assertEquals(lastModified, requests[0].ifRange)
        assertEquals(listOf(cut.toLong()), f.resumedFrom, "continues from the byte it stopped at")
        assertContentEquals(a, f.target.readBytes())
    }

    @Test
    fun aChangedFileUnderTheDateComesWholeAs200AndIsRewrittenNotSpliced() {
        val old = Representation(a, "W/\"a1\"", lastModified, dateLater)
        val new = Representation(b, "W/\"b1\"", "Wed, 02 Dec 2026 09:00:00 GMT", dateLater)
        assertEquals(a.size, b.size) // the size alone could not tell them apart
        val f = resume(old, new)
        noWeakTagSent()
        assertEquals(lastModified, requests[0].ifRange)
        assertTrue(f.resumedFrom.isEmpty())
        assertTrue(f.responses.first().startsWith("200 from $cut: Restart"), f.responses.toString())
        assertContentEquals(b, f.target.readBytes())
        assertEquals("Wed, 02 Dec 2026 09:00:00 GMT", f.lastModified, "the new file's validators are kept for its next resume")
    }

    @Test
    fun aWholePartFileAnsweredWith200IsRewrittenNotTakenAsComplete() {
        val old = Representation(a, "\"a1\"", lastModified, dateLater)
        val new = Representation(b, "\"b1\"", "Wed, 02 Dec 2026 09:00:00 GMT", dateLater)
        val f = resume(old, new, have = a.size)
        assertEquals("bytes=${a.size}-", requests[0].range)
        assertEquals("\"a1\"", requests[0].ifRange)
        assertTrue(f.responses.first().startsWith("200 from ${a.size}: Restart"), f.responses.toString())
        assertContentEquals(b, f.target.readBytes())
    }

    @Test
    fun withNeitherAndNoHashTheDownloadStartsOver() {
        val r = Representation(a, "W/\"a1\"", null, dateLater)
        val f = resume(r, r)
        assertEquals(1, requests.size)
        assertNull(requests[0].range, "no Range: the part file was dropped")
        assertNull(requests[0].ifRange)
        assertTrue(f.responses.first().startsWith("no strong validator and no SHA-256: starting over (had $cut)"), f.responses.toString())
        assertTrue(f.resumedFrom.isEmpty())
        assertContentEquals(a, f.target.readBytes())
    }

    @Test
    fun aDateTooCloseToTheResponseIsWeakSoWithNoHashTheDownloadStartsOver() {
        val r = Representation(a, null, lastModified, "Tue, 01 Dec 2026 10:00:30 GMT") // 30 s: §8.8.2.2 wants 60
        val f = resume(r, r)
        assertNull(requests[0].range)
        assertNull(requests[0].ifRange)
        assertContentEquals(a, f.target.readBytes())
    }

    @Test
    fun withNeitherButACatalogHashTheResumeAppendsWithNoIfRange() {
        val r = Representation(a, "W/\"a1\"", null, dateLater)
        val f = resume(r, r, sha256 = sha(a))
        noWeakTagSent()
        assertEquals("bytes=$cut-", requests[0].range)
        assertNull(requests[0].ifRange)
        assertEquals(listOf(cut.toLong()), f.resumedFrom)
        assertEquals(sha(a), f.sha256)
        assertContentEquals(a, f.target.readBytes())
    }

    @Test
    fun withNeitherAChangedFileSplicedByTheResumeIsCaughtByTheHash() {
        val old = Representation(a, "W/\"a1\"", null, dateLater)
        val new = Representation(b, "W/\"b1\"", null, dateLater)
        val e = assertFailsWith<PackDownloader.HashMismatch> { resume(old, new, sha256 = sha(a)) }
        assertTrue(e.message!!.contains("hash mismatch"), e.message)
        assertNull(requests[0].ifRange)
        assertFalse(File(dir, "t-dem.pmtiles.part").exists(), "the spliced part file is deleted")
        assertFalse(File(dir, "t-dem.pmtiles").exists(), "and never installed")
    }

    // --- T592: a state file that cannot be saved ---

    /** Every save of pack `t`'s state fails: a folder stands where its temporary file goes. Returns the state file. */
    private fun savesFail(): File {
        val state = File(dir, ".downloads/t.json")
        assertTrue(File(state.path + ".tmp").mkdirs())
        return state
    }

    /** Whether the worker took [job] up ([PackDownloader.job] `running`; past that it needs Android). */
    private fun ran(job: PackDownloader.Job): Boolean {
        val until = System.nanoTime() + 5_000_000_000L
        while (job.state == "queued" && System.nanoTime() < until) Thread.sleep(10)
        return job.state != "queued"
    }

    @Test
    fun aSaveThatFailsAtTheStartKeepsTheStateFileAndTheJobRuns() {
        val state = savesFail()
        val text = """{"name":"t","demUrl":"http://127.0.0.1/t-dem.pmtiles","vectorUrl":"http://127.0.0.1/t-outdoors.pmtiles","files":[]}"""
        state.writeText(text)
        val logged = ArrayList<String>()
        val d = downloader().apply { log = { m, _ -> logged += m } }
        d.resumePending()
        assertEquals(text, state.takeIf { it.isFile }?.readText(), "the state the next start resumes from")
        assertTrue(ran(d.job("t")!!), "the job runs")
        assertTrue("the download state of t could not be saved" in logged, logged.toString())
    }

    @Test
    fun aStateFileThatCannotBeParsedIsDroppedAndTheOthersResume() {
        val bad = File(dir, ".downloads/bad.json").apply { parentFile.mkdirs(); writeText("{\"name\":") }
        File(dir, ".downloads/t.json").writeText("""{"name":"t","demUrl":"http://127.0.0.1/t-dem.pmtiles","vectorUrl":"http://127.0.0.1/t-outdoors.pmtiles"}""")
        val d = downloader().apply { log = { _, _ -> } }
        d.resumePending()
        assertFalse(bad.exists())
        assertTrue(ran(d.job("t")!!))
    }

    /** T590: a graph fetched alone is no job any more, so its map is not busy and becomes an area; nothing of it is deleted. */
    @Test
    fun anOlderAppsFetchOfAGraphAloneIsDropped() {
        val alone = File(dir, ".downloads/t.json").apply { parentFile.mkdirs(); writeText("""{"name":"t","demUrl":"t-dem.pmtiles","vectorUrl":"t-outdoors.pmtiles","graphOnly":true,"graph":{"target":"x.graph"}}""") }
        val other = File(dir, ".downloads/note.txt").apply { writeText("x") }
        val part = File(dir, "x.graph.part").apply { writeText("x") }
        val said = ArrayList<String>()
        val d = downloader().apply { log = { m, _ -> said += m } }
        repeat(2) { d.resumePending() }
        assertNull(d.job("t"))
        assertFalse(alone.exists())
        assertEquals(1, said.size, "$said")
        assertTrue(other.isFile && part.isFile)
    }

    /** T590: the maps go on once no job counts any more, also where the last one failed or was cancelled. */
    @Test
    fun aJobThatFailsOrIsCancelledIsOverBeforeItSaysSo() {
        val left = Collections.synchronizedList(ArrayList<Int>())
        val d = downloader().apply { log = { _, _ -> }; clock = { 1L }; freeOverride = 0L }
        d.over = { left += d.activeCount() }
        fun start(name: String) = d.startCatalog(name, mapOf(io.github.jasondorjeshort.dystopo.packs.PackRole.DEM to Triple("http://127.0.0.1/$name-dem.pmtiles", "00", 1_000L)), emptySet(), update = false, catalog = emptyMap())
        fun awaits(n: Int) { val until = System.nanoTime() + 5_000_000_000L; while (left.size < n && System.nanoTime() < until) Thread.sleep(10) }
        val job = start("rainier")
        awaits(1)
        assertEquals("failed", job.state)
        assertEquals(DownloadStatus.Failure.SPACE, job.failure)
        assertEquals(listOf(0), left.toList())
        assertTrue(d.cancel("rainier"))
        assertEquals(listOf(0, 0), left.toList())
        assertFalse(d.cancel("rainier"))
        assertEquals(2, left.size, "there was nothing to cancel")
    }

    @Test
    fun aSaveThatFailsStrandsNeitherANewDownloadNorARetry() {
        savesFail()
        val d = downloader().apply { log = { _, _ -> } }
        val url = "http://127.0.0.1/t-dem.pmtiles"
        val files = mapOf(io.github.jasondorjeshort.dystopo.packs.PackRole.DEM to Triple(url, "00", 1L))
        runCatching { d.startCatalog("t", files, emptySet(), update = false, catalog = emptyMap()) }
        val job = d.job("t")!!
        assertTrue(ran(job), "a new download runs")
        job.state = "failed"
        runCatching { d.retry("t") }
        assertTrue(ran(job), "a retry runs")
    }

    @Test
    fun theValidatorRules() {
        assertEquals("\"x\"", PackDownloader.ifRange("\"x\"", null, null))
        assertEquals("\"x\"", PackDownloader.ifRange(" \"x\" ", lastModified, dateLater))
        assertNull(PackDownloader.ifRange("W/\"x\"", null, dateLater))
        assertEquals(lastModified, PackDownloader.ifRange("W/\"x\"", lastModified, dateLater))
        assertNull(PackDownloader.ifRange("w/\"x\"", null, null), "not a strong tag either")
        assertNull(PackDownloader.ifRange("x", null, null), "unquoted: not an entity tag")
        assertEquals(lastModified, PackDownloader.ifRange(null, lastModified, "Tue, 01 Dec 2026 10:01:00 GMT"), "60 s is enough")
        assertNull(PackDownloader.ifRange(null, lastModified, "Tue, 01 Dec 2026 10:00:59 GMT"), "59 s is not")
        assertNull(PackDownloader.ifRange(null, lastModified, null), "no Date: the date is weak")
        assertNull(PackDownloader.ifRange(null, "yesterday", dateLater), "not an HTTP-date")
        assertNull(PackDownloader.ifRange(null, null, dateLater))
    }
}
