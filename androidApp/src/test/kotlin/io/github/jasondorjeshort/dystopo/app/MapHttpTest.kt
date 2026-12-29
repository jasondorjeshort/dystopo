package io.github.jasondorjeshort.dystopo.app

import okhttp3.Request
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapHttpTest {
    /** One request answered with `tile` after [ms]. */
    private fun <T> slowServer(ms: Long, use: (String) -> T): T = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { s ->
        thread(isDaemon = true) {
            runCatching {
                s.accept().use { c ->
                    c.getInputStream().bufferedReader().let { r -> while (!r.readLine().isNullOrEmpty()) Unit }
                    Thread.sleep(ms)
                    c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\ntile".toByteArray())
                }
            }
        }
        use("http://127.0.0.1:${s.localPort}/contours/14/2647/5779.pbf")
    }

    @Test
    fun aTileThatTakesLongerThanMapLibresOwnTenSecondsIsStillTaken() = slowServer(10_600) { url ->
        MapHttp.client().newCall(Request.Builder().url(url).build()).execute().use { assertEquals("tile", it.body!!.string()) }
    }

    @Test
    fun anAnswerThatNeverComesIsGivenUp() = slowServer(5_000) { url ->
        assertFailsWith<SocketTimeoutException> { MapHttp.client(answerMs = 200).newCall(Request.Builder().url(url).build()).execute() }
        Unit
    }

    @Test
    fun asManyRequestsAtOnceAsMapLibresOwnClient() = assertEquals(20, MapHttp.client().dispatcher.maxRequestsPerHost)

    @Test
    fun aHoldTakesItsCountOfItsKind() {
        val h = MapHttp.Hold("contours", 12_000, 2)
        assertFalse(h.takes("/osm/14/2647/5779.pbf"))
        assertTrue(h.takes("/contours/14/2647/5779.pbf"))
        assertTrue(h.takes("/contours/14/2648/5779.pbf"))
        assertFalse(h.takes("/contours/14/2648/5778.pbf"))
        assertEquals(listOf(0, 2, 0), listOf("left", "held", "ended").map { h.json()[it] })
    }

    @Test
    fun aHoldOfOneZoomSaysWhatItHeldToTheEnd() {
        val h = MapHttp.Hold("contours", 1, 2, z = 15)
        h.back("/contours/11/331/722.pbf")
        h.back("/contours/15/5298/11555.pbf")
        assertEquals(listOf<Any?>(1, 1, listOf("/contours/15/5298/11555.pbf")), listOf("left", "ended", "paths").map { h.json()[it] })
    }
}
