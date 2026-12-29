package io.github.jasondorjeshort.dystopo.app

import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * T586: the client MapLibre asks this app's loopback server with. MapLibre's own gives a tile up after 10 s without an answer, and a
 * tile given up is not asked for again while it stays in view (its tile loader drops the request with the error): the
 * map kept coarse contours, and never came to rest, on a phone that was busy for longer, as in the seconds after a start on a new
 * area. Every request of MapLibre's goes to our own server, which answers each one or closes it, so a late tile is only late.
 */
internal object MapHttp {
    /** How long an answer may take. The server's own bounds on a source that does not answer are much shorter. */
    const val ANSWER_MS = 120_000L

    /** At once to one host, as MapLibre's own client has it. */
    private const val AT_ONCE = 20

    fun client(answerMs: Long = ANSWER_MS): OkHttpClient =
        OkHttpClient.Builder().dispatcher(Dispatcher().apply { maxRequestsPerHost = AT_ONCE }).readTimeout(answerMs, TimeUnit.MILLISECONDS).build()

    @Volatile private var installing: Thread? = null

    /** Makes the client on a thread of its own: its classes cost the main thread too much at launch. */
    fun install() {
        installing = Thread({ HttpRequestUtil.setOkHttpClient(client() as Call.Factory) }, "map-http").apply { isDaemon = true; start() }
    }

    /** Before the first style, whose requests are to be this client's; done long before then, as a rule. */
    fun ready() {
        installing?.join(2_000)
        installing = null
    }

    // ---- debug builds: answers held back, so a slow phone can be had on a fast one ----

    /** The next [count] answers of [kind] (`contours`, `dem`, `osm`, ...), of zoom [z] alone if given, wait [ms] each. */
    class Hold(val kind: String, val ms: Long, count: Int, val z: Int? = null) {
        private val left = AtomicInteger(count)
        private val paths = CopyOnWriteArrayList<String>()
        private val ended = AtomicInteger()

        fun takes(path: String): Boolean {
            if (!path.startsWith(if (z == null) "/$kind/" else "/$kind/$z/") || left.getAndUpdate { if (it > 0) it - 1 else 0 } <= 0) return false
            paths += path
            return true
        }

        fun back(path: String) {
            if (!takes(path)) return
            Thread.sleep(ms)
            ended.incrementAndGet()
        }

        /** `ended`: how many of the `held` have waited their whole time. */
        fun json(): Map<String, Any?> = linkedMapOf("kind" to kind, "z" to z, "ms" to ms, "left" to left.get(), "held" to paths.size, "ended" to ended.get(), "paths" to paths.toList())
    }

    @Volatile var hold: Hold? = null

    /** Called by the server's worker before it answers [path]. */
    fun holdBack(path: String) {
        hold?.back(path)
    }
}
