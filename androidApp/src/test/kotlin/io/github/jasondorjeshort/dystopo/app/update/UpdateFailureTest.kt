package io.github.jasondorjeshort.dystopo.app.update

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ProtocolException
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T247: a failed update check says one sentence per kind, keeps the code and the raw text, and retries a 5xx, a timeout or (T540) a cut connection once. */
class UpdateFailureTest {
    @Test
    fun a5xxIsGitHubNotAnswering() {
        val f = UpdateFailure.of(UpdateFailure.HttpStatus(504, "HTTP 504 from api.github.com"))
        assertEquals(UpdateFailure.Kind.SERVER, f.kind)
        assertEquals(504, f.code)
        assertEquals("GitHub did not answer. Try again later.", f.sentence)
        assertEquals("HTTP 504 from api.github.com", f.detail)
        assertTrue(f.retryable)
        assertEquals(listOf("Kind: server, HTTP 504", "HTTP 504 from api.github.com", "Tried twice, 60 s apart"), f.technical(2))
        assertEquals(UpdateFailure.Kind.SERVER, UpdateFailure.of(UpdateFailure.HttpStatus(500, "HTTP 500 from x")).kind)
    }

    @Test
    fun aTimeoutSaysTheSameAndRetries() {
        val f = UpdateFailure.of(SocketTimeoutException("Read timed out"))
        assertEquals(UpdateFailure.Kind.TIMEOUT, f.kind)
        assertNull(f.code)
        assertEquals("GitHub did not answer. Try again later.", f.sentence)
        assertEquals("Read timed out (SocketTimeoutException)", f.detail)
        assertTrue(f.retryable)
        assertEquals(listOf("Kind: timeout", "Read timed out (SocketTimeoutException)"), f.technical(1))
    }

    @Test
    fun aNetworkErrorIsNoConnection() {
        for (e in listOf(UnknownHostException("Unable to resolve host \"api.github.com\""), ConnectException("failed to connect to /10.0.2.2 (port 8691)"))) {
            val f = UpdateFailure.of(e)
            assertEquals(UpdateFailure.Kind.NETWORK, f.kind, e.toString())
            assertEquals("No connection.", f.sentence)
            assertFalse(f.retryable)
            assertTrue(f.detail.startsWith(e.message!!))
        }
    }

    @Test
    fun anUnreadableAnswerIsAParseError() {
        val e = runCatching { UpdateFeed.parseReleases("<html>not a list</html>") }.exceptionOrNull()!!
        val f = UpdateFailure.of(e)
        assertEquals(UpdateFailure.Kind.PARSE, f.kind)
        assertEquals("Could not read the release list.", f.sentence)
        assertFalse(f.retryable)
        val g = UpdateFailure.of(runCatching { UpdateFeed.parseReleases("{\"message\": \"Not Found\"}") }.exceptionOrNull()!!)
        assertEquals(UpdateFailure.Kind.PARSE, g.kind)
    }

    @Test
    fun a4xxAndTheRestAreOther() {
        val f = UpdateFailure.of(UpdateFailure.HttpStatus(403, "HTTP 403 from api.github.com (rate limited; try later)"))
        assertEquals(UpdateFailure.Kind.OTHER, f.kind)
        assertEquals(403, f.code)
        assertFalse(f.retryable)
        assertEquals("The update check did not work. Try again later.", f.sentence)
        assertEquals(UpdateFailure.Kind.OTHER, UpdateFailure.of(IOException("too many redirects from x")).kind)
        assertEquals("IOException", UpdateFailure.of(IOException()).detail)
    }

    @Test
    fun oneQuietRetryForA5xxOrATimeout() {
        val server = UpdateFailure.of(UpdateFailure.HttpStatus(504, "HTTP 504"))
        val slept = mutableListOf<Long>()
        val tries = mutableListOf<Int>()
        // Both fail: two attempts a minute apart, the second's failure is the result.
        val r = UpdateFailure.withOneRetry(60_000, { slept += it }) { tries += it; server }
        assertEquals(listOf(1, 2), tries)
        assertEquals(listOf(60_000L), slept)
        assertEquals(server, r.failure)
        assertEquals(2, r.attempts)
        // The second succeeds: no failure shown.
        val ok = UpdateFailure.withOneRetry(60_000, { slept += it }) { if (it == 1) UpdateFailure.of(SocketTimeoutException("t")) else null }
        assertNull(ok.failure)
        assertEquals(2, ok.attempts)
    }

    @Test
    fun noRetryForANetworkOrParseErrorOrASuccess() {
        for (f in listOf(UpdateFailure.of(UnknownHostException("h")), UpdateFailure.of(IllegalArgumentException("JSON: x")), null)) {
            var calls = 0
            val r = UpdateFailure.withOneRetry(60_000, { error("no sleep for $f") }) { calls++; f }
            assertEquals(1, calls)
            assertEquals(1, r.attempts)
            assertEquals(f, r.failure)
        }
    }

    /** T540: a connection that broke off, in the classes Android's client throws. */
    @Test
    fun aCutConnectionHasItsOwnKindAndRetries() {
        val cuts = listOf(
            ProtocolException("unexpected end of stream"),
            EOFException("the download stopped at 400 of 1000 bytes"),
            SocketException("Connection reset"),
            SSLException("Read error: I/O error during system call, Connection reset by peer"),
            IOException("unexpected end of stream on Connection", EOFException("not found: limit=0")),
        )
        for (e in cuts) {
            val f = UpdateFailure.of(e)
            assertEquals(UpdateFailure.Kind.CUT, f.kind, e.toString())
            assertEquals("The connection was cut. Try again later.", f.sentence)
            assertEquals("${e.message} (${e.javaClass.simpleName})", f.detail)
            assertTrue(f.retryable)
        }
        assertEquals(listOf("Kind: cut", "unexpected end of stream (ProtocolException)", "Tried twice, 60 s apart"), UpdateFailure.of(cuts[0]).technical(2))
        // A certificate that is not accepted is no cut: trying again would not help.
        assertEquals(UpdateFailure.Kind.OTHER, UpdateFailure.of(SSLHandshakeException("Trust anchor not found")).kind)
    }

    @Test
    fun a4xxIsNotRetried() {
        for (code in listOf(403, 404, 429)) {
            var calls = 0
            val r = UpdateFailure.withOneRetry(60_000, { error("no sleep for $code") }) { calls++; UpdateFailure.of(UpdateFailure.HttpStatus(code, "HTTP $code")) }
            assertEquals(1, calls)
            assertEquals(1, r.attempts)
            assertEquals(code, r.failure?.code)
        }
    }

    /** Serves [body] on the loopback, `Content-Length` its full size, but only the first [sent] bytes of each answer. */
    private fun <T> serving(body: ByteArray, sent: List<Int>, use: (String) -> T): T =
        ServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                for (n in sent) server.accept().use { s ->
                    val request = s.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) Unit
                    s.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body, 0, n)
                        flush()
                    }
                }
            }
            use("http://127.0.0.1:${server.localPort}/dystopo.apk")
        }

    /** One attempt as [Updater.check] makes it: the body into [part] by [Updater.receive], a failure by its kind. */
    private fun fetch(url: String, part: File): UpdateFailure? {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        return try {
            Updater.receive({ c.inputStream }, part, c.contentLengthLong) {}
            null
        } catch (e: IOException) {
            UpdateFailure.of(e)
        } finally {
            c.disconnect()
        }
    }

    private val body = ByteArray(200_000) { (it * 31).toByte() }

    @Test
    fun aTruncatedDownloadIsRetriedOnceAndStartsOver() {
        val part = File.createTempFile("dystopo-update", ".part")
        try {
            val slept = mutableListOf<Long>()
            val seen = mutableListOf<UpdateFailure.Kind?>()
            val r = serving(body, listOf(70_000, body.size)) { url ->
                UpdateFailure.withOneRetry(60_000, { slept += it; assertFalse(part.exists(), "the half file is deleted") }) { fetch(url, part).also { f -> seen += f?.kind } }
            }
            assertEquals(listOf(UpdateFailure.Kind.CUT, null), seen)
            assertNull(r.failure)
            assertEquals(2, r.attempts)
            assertEquals(listOf(60_000L), slept)
            assertContentEquals(body, part.readBytes())
        } finally {
            part.delete()
        }
    }

    @Test
    fun aDownloadCutTwiceIsShownAndLeavesNoFile() {
        val part = File.createTempFile("dystopo-update", ".part")
        try {
            val r = serving(body, listOf(70_000, 90_000)) { url -> UpdateFailure.withOneRetry(60_000, {}) { fetch(url, part) } }
            assertEquals(UpdateFailure.Kind.CUT, r.failure?.kind)
            assertEquals(2, r.attempts)
            assertFalse(part.exists())
        } finally {
            part.delete()
        }
    }

    @Test
    fun theDelayIsAMinute() {
        assertEquals(60_000L, UpdateFailure.RETRY_DELAY_MS)
    }
}
