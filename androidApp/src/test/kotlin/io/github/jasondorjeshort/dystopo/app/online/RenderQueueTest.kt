package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ElevationImageDecoder
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * T527 (issues #36 to #38): the direct sources' renders on a bounded pool, shared by key, waited for by composing futures
 * ([SharedRenders], [WorkPool]); before, every waiter was a thread of a pool without a bound, and a pan far from any pack
 * started hundreds. The contour windows and syntheses here are made the way `DirectSources` makes them: a window queues its
 * tiles and waits for all with one timeout on its own thread; a synthesis queues its sources, renders on its own thread those
 * no worker took yet, then samples a [DemPyramid] whose fetch is [synthesisFetch].
 */
class RenderQueueTest {
    private class Stale(key: String) : RuntimeException("stale $key")

    /** A cold synthetic source: each render takes [ms]; tile 10/500/400's west half has no data (NaN), so the pyramid walks its ancestors. */
    private class Source(val ms: Long = 15) {
        val cache = ConcurrentHashMap<String, ByteArray>()
        val renders = ConcurrentHashMap<String, AtomicInteger>()
        val failOnce = ConcurrentHashMap.newKeySet<String>()

        fun key(z: Int, x: Int, y: Int) = "$z/$x/$y"

        fun render(z: Int, x: Int, y: Int): ByteArray {
            val k = key(z, x, y)
            renders.getOrPut(k) { AtomicInteger() }.incrementAndGet()
            Thread.sleep(ms)
            if (failOnce.remove(k)) throw IOException("range read failed for $k")
            val nan = if (z == 10 && x == 500 && y == 400) 1 else 0
            return byteArrayOf(z.toByte(), nan.toByte()).also { cache[k] = it }
        }
    }

    private val decoder = object : ElevationImageDecoder {
        override fun decode(bytes: ByteArray): ArgbImage = error("not used")
        override fun elevations(bytes: ByteArray, width: Int, height: Int): FloatArray =
            FloatArray(width * height) { i -> if (bytes[1].toInt() == 1 && i % width < width / 2) Float.NaN else bytes[0] * 100f }
    }

    private fun renderer(pool: WorkPool, src: Source) = SharedRenders<ByteArray>(pool, kept = { src.cache[it] }) { Stale(it) }

    /** As `DirectSources.renderAsync`: a cached tile at once, else queued. */
    private fun async(r: SharedRenders<ByteArray>, src: Source, z: Int, x: Int, y: Int, wanted: (() -> Boolean)? = null): CompletableFuture<ByteArray> =
        src.cache[src.key(z, x, y)]?.let { CompletableFuture.completedFuture(it) } ?: r.submit(src.key(z, x, y), 0, wanted) { src.render(z, x, y) }

    /** As `DirectSources.rendered`: a cached tile, else claimed and rendered here or waited for. */
    private fun sync(r: SharedRenders<ByteArray>, src: Source, z: Int, x: Int, y: Int): ByteArray =
        src.cache[src.key(z, x, y)] ?: r.await(src.key(z, x, y), null) { src.render(z, x, y) }

    /** As `DirectSources.synthesize`: z12 tile [x], [y] from its z10 ancestor and the neighbours its edge reaches. */
    private fun synthesize(r: SharedRenders<ByteArray>, src: Source, x: Int, y: Int): FloatArray {
        val sources = DirectSources.synthesisSources(io.github.jasondorjeshort.dystopo.geo.TileId(12, x, y), 10)
        for (s in sources) runCatching { async(r, src, s.z, s.x, s.y) }
        for (s in sources) runCatching { sync(r, src, s.z, s.x, s.y) }
        val pyramid = DemPyramid(8, 10, decoder, cacheTiles = 8, fetch = synthesisFetch(10, cached = { z, x2, y2 -> src.cache[src.key(z, x2, y2)] }) { z, x2, y2 -> sync(r, src, z, x2, y2) })
        return pyramid.window(12, x * 256, y * 256, 256, 256).values
    }

    @Test
    fun manyContourWindowsOverAColdSourceAllFinishOnTwoWorkers() {
        val pool = WorkPool("test-render", 2)
        val src = Source()
        val r = renderer(pool, src)
        val callers = 48 // the loopback server's wait pool
        val done = CountDownLatch(callers)
        val errors = ConcurrentHashMap.newKeySet<Throwable>()
        val nanCells = AtomicInteger()
        repeat(callers) { i ->
            thread(name = "caller-$i") {
                try {
                    // A contour window: nine z10 tiles queued, waited for together with one timeout on this thread.
                    val cx = 499 + i % 3
                    val window = (cx - 1..cx + 1).flatMap { x -> (399..401).map { y -> async(r, src, 10, x, y) } }
                    CompletableFuture.allOf(*window.toTypedArray()).get(20, TimeUnit.SECONDS)
                    // A deeper tile of the same view, synthesized on this thread (the ancestor with NaN cells in it).
                    val values = synthesize(r, src, 2000 + i % 4, 1600 + i % 4)
                    nanCells.addAndGet(values.count { it.isNaN() })
                } catch (e: Throwable) {
                    errors += e
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(60, TimeUnit.SECONDS), "every caller finished (none hangs)")
        assertTrue(errors.isEmpty(), "no failures: $errors")
        assertTrue(pool.peakThreads <= 2, "the workers never pass the bound (${pool.peakThreads})")
        assertTrue(src.renders.values.all { it.get() == 1 }, "each tile rendered once, whoever asked: ${src.renders.filterValues { it.get() > 1 }}")
        assertTrue(src.renders.keys.none { it.startsWith("8/") || it.startsWith("9/") }, "no ancestor rendered for the NaN cells: ${src.renders.keys.filter { !it.startsWith("10/") }}")
        assertTrue(nanCells.get() > 0, "the cells the top tile lacks stay NaN (no ancestor was on the phone)")
        assertEquals(0, r.size, "nothing left in flight")
    }

    /**
     * T554: an asker reads the cache (a miss) before it joins the queue; a render that finishes between the two has put its
     * tile in the cache and left the in-flight set, so the asker finds neither. Forced here step by step, for both ways to
     * ask: the late asker gets the finished tile, not a second render.
     */
    @Test
    fun aRenderThatFinishesBetweenAnAskersCacheMissAndItsJoinIsNotMadeAgain() {
        val src = Source(ms = 0)
        val r = renderer(WorkPool("test-render", 1), src)
        for ((x, ask) in listOf<Pair<Int, (String) -> ByteArray>>(
            6 to { k -> r.await(k, null) { src.render(10, 6, 6) } },
            7 to { k -> r.submit(k, 0, null) { src.render(10, 7, 7) }.get(5, TimeUnit.SECONDS) },
        )) {
            val key = src.key(10, x, x)
            assertEquals(null, src.cache[key], "the late asker's look at the cache: a miss")
            val first = sync(r, src, 10, x, x) // another asker's render starts, is kept and leaves the queue
            assertEquals(0, r.size)
            val late = ask(key) // the late asker goes on to the queue
            assertEquals(1, src.renders[key]!!.get(), "$key rendered once")
            assertTrue(late === first, "$key: the kept tile")
        }
        assertEquals(0, r.size, "nothing left in flight")
    }

    @Test
    fun anAncestorAlreadyOnThePhoneFillsTheNanCellsWithoutARender() {
        val src = Source(ms = 0)
        val r = renderer(WorkPool("test-render", 2), src)
        for (x in 249..251) for (y in 199..201) src.cache[src.key(9, x, y)] = byteArrayOf(9, 0) // the ancestor and its ring
        val values = synthesize(r, src, 2000, 1600)
        assertTrue(values.none { it.isNaN() }, "filled from the cached z9 ancestor")
        assertTrue(src.renders.keys.none { it.startsWith("9/") || it.startsWith("8/") })
    }

    @Test
    fun aFailureReachesEveryWaiterOnceAndTheNextAskRendersAgain() {
        val pool = WorkPool("test-render", 1)
        val src = Source(ms = 100)
        val r = renderer(pool, src)
        src.failOnce += "10/1/1"
        val a = async(r, src, 10, 1, 1)
        val b = async(r, src, 10, 1, 1) // joins a, no second render
        assertTrue(a === b)
        assertFailsWith<IOException> { r.await("10/1/1", null) { src.render(10, 1, 1) } } // waits for the same render
        assertEquals("range read failed for 10/1/1", assertFailsWith<ExecutionException> { a.get(5, TimeUnit.SECONDS) }.cause?.message)
        assertEquals(1, src.renders["10/1/1"]!!.get(), "the failed render ran once for its three askers")
        // The failure is not kept: the next ask makes a new render (Kotlin's lazy re-ran the failed block once per waiter).
        assertEquals(10, async(r, src, 10, 1, 1).get(5, TimeUnit.SECONDS)[0].toInt())
        assertEquals(2, src.renders["10/1/1"]!!.get())
    }

    @Test
    fun aQueuedRenderNobodyWantsIsDroppedAndTheNextAskRendersIt() {
        val pool = WorkPool("test-render", 1)
        val src = Source(ms = 0)
        val r = renderer(pool, src)
        val hold = CountDownLatch(1)
        pool.submit { hold.await(5, TimeUnit.SECONDS) } // the only worker is busy
        var inView = true
        val f = async(r, src, 10, 2, 2) { inView }
        inView = false // the view moved on before the render's turn
        hold.countDown()
        assertTrue(assertFailsWith<ExecutionException> { f.get(5, TimeUnit.SECONDS) }.cause is Stale)
        assertEquals(null, src.renders["10/2/2"], "never rendered")
        assertEquals(1L, pool.dropped.get())
        // Asked again (the map's own tile, no `wanted`): a new render.
        assertEquals(10, sync(r, src, 10, 2, 2)[0].toInt())
        assertEquals(1, src.renders["10/2/2"]!!.get())
    }

    @Test
    fun anAskerThatWantsItKeepsAQueuedRenderAndPurgeDropsTheRest() {
        val pool = WorkPool("test-render", 1)
        val src = Source(ms = 0)
        val r = renderer(pool, src)
        val hold = CountDownLatch(1)
        pool.submit { hold.await(5, TimeUnit.SECONDS) }
        val gone = async(r, src, 10, 3, 3) { false }
        val shared = async(r, src, 10, 4, 4) { false }
        r.joinRunning("10/4/4") { true } // a second window still wants this one
        assertEquals(1, pool.purge(), "only the render nobody wants is dropped")
        hold.countDown()
        assertTrue(assertFailsWith<ExecutionException> { gone.get(5, TimeUnit.SECONDS) }.cause is Stale)
        assertEquals(10, shared.get(5, TimeUnit.SECONDS)[0].toInt())
    }

    @Test
    fun aCallerThatBlocksAnywayRendersAQueuedTileItselfAndTheWorkerSkipsIt() {
        val pool = WorkPool("test-render", 1)
        val src = Source(ms = 0)
        val r = renderer(pool, src)
        val hold = CountDownLatch(1)
        pool.submit { hold.await(10, TimeUnit.SECONDS) }
        val f = async(r, src, 10, 5, 5)
        val t0 = System.nanoTime()
        assertEquals(10, sync(r, src, 10, 5, 5)[0].toInt()) // claimed and rendered here, not after the busy worker
        assertTrue(System.nanoTime() - t0 < 5_000_000_000L)
        assertTrue(f.isDone)
        hold.countDown()
        Thread.sleep(100)
        assertEquals(1, src.renders["10/5/5"]!!.get(), "the worker found it claimed")
    }

    @Test
    fun theQueueNeverRefusesAndTheWorkersStayAtTheBound() {
        val pool = WorkPool("test-request", 2)
        val ran = AtomicInteger()
        val done = CountDownLatch(500)
        repeat(500) { i -> pool.submit(rank = i % 3) { Thread.sleep(1); ran.incrementAndGet(); done.countDown() } }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertEquals(500, ran.get())
        assertTrue(pool.peakThreads <= 2)
        assertTrue(pool.peakQueued.get() > 0)
    }
}
