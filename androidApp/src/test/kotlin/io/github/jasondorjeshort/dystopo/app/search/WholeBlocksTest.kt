package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.HeldPicks
import io.github.jasondorjeshort.dystopo.app.areas.Areas.Record
import io.github.jasondorjeshort.dystopo.app.routing.Square
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.HeldPart
import io.github.jasondorjeshort.dystopo.packs.Holdings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T620: a block of an unfinished area is looked at when it is asked for and again when its ground changed, and what is found is what a look at everything finds. */
class WholeBlocksTest {
    private companion object {
        /** The corner of the made-up store (`ManyBlocks`), at the Bonneville Salt Flats. */
        const val X = 376
        const val Y = 767
    }

    /** An area over [side] by [side] squares from the corner on. */
    private fun area(id: String, side: Int, zoom: Int = 14, heights: Int = 13): Record {
        val shape = AreaShape.Box(WebMercator.xToLon(X + 0.05, 11), WebMercator.yToLat(Y + side - 0.05, 11), WebMercator.xToLon(X + side - 0.05, 11), WebMercator.yToLat(Y + 0.05, 11))
        return Record(id, id, AreaOfInterest(shape, 8, zoom, id, heights), 5L, state = "partial", source = "src")
    }

    /** What the phone holds, the picks over it as the app makes them, and [now] over those. */
    private inner class Phone(records: List<Record>) {
        val tiles = HashMap<BlockKey, BlockTiles>()
        var records = records
            set(v) { field = v; holdings = v.map { holding(it.id) } }
        var loading = false
        var clock = 0L
        val picked = AtomicInteger()
        private fun holding(id: String) = Holdings.Holding(id, Holdings.Kind.AREA, Holdings.Stored(8, 14), Holdings.Stored(8, 15), id = "area:$id", cells = { _, _, _, _ -> true }, parts = { key ->
            tiles[key]?.let { t -> listOf(HeldPart(BlockCopy("src/${key.layer.route}", "src", t.depth(key), 1), t, setOf("area:$id"))) }.orEmpty()
        })
        private var holdings = records.map { holding(it.id) }
        val picks = HeldPicks({ holdings }, { loading }, { clock }) { true }
        private fun block(k: BlockKey): HeldBlock { picked.incrementAndGet(); return picks.block(k) }

        val now = WholeBlocks(::block, { picks.generation }, { this.records }, { clock }, ground = { picks.groundOf(it.x, it.y) })

        /** As it was before T620: everything is looked at again after any change. */
        val before = WholeBlocks(::block, { picks.generation }, { this.records }, { clock })

        /** A look at everything, with nothing kept from an earlier one. */
        fun afresh() = WholeBlocks({ Holdings.block(it, holdings) }, { 0L }, { this.records })

        fun put(key: BlockKey, depth: Int = key.holds) { tiles[key] = BlockTiles.whole(key, depth); picks.blockChanged(key, again = false) }
        fun drop(key: BlockKey) { tiles -= key; picks.blockChanged(key, again = true) }

        /** One tile as the loose store tells it. */
        fun land(key: BlockKey, z: Int, x: Int, y: Int) {
            tiles[key] = (tiles[key] ?: BlockTiles()).plus(BlockTiles.index(key, z, x, y))
            val name = "src/${key.layer.route}/$z/$x/$y.${if (key.layer == BlockLayer.MAP) "pbf" else "png"}"
            picks.indexChanged(name, true)
            picks.stored(name)
        }

        /** One tile the loose store evicts or clears: it tells no more than this. */
        fun evict(key: BlockKey, z: Int, x: Int, y: Int) {
            val left = (tiles[key] ?: return) - BlockTiles().plus(BlockTiles.index(key, z, x, y))
            if (left.count == 0) tiles -= key else tiles[key] = left
            picks.indexChanged("src/${key.layer.route}/$z/$x/$y.${if (key.layer == BlockLayer.MAP) "pbf" else "png"}", false)
        }
        fun later() { clock += 1_000_000 }
        inline fun picks(work: () -> Unit): Int { val was = picked.get(); work(); return picked.get() - was }
    }

    private fun blocksOf(s: Square) = listOf(BlockKey(BlockLayer.MAP, 11, s.x, s.y)) + (0 until 16).map { BlockKey(BlockLayer.ELEVATION, 13, s.x * 4 + it % 4, s.y * 4 + it / 4) }

    private fun tileOf(k: BlockKey, r: Random): Triple<Int, Int, Int> {
        val all = ArrayList<Triple<Int, Int, Int>>()
        BlockTiles.forEach(k) { z, x, y -> all += Triple(z, x, y) }
        return all.random(r)
    }

    @Test
    fun overRandomChangesTheSameBlocksAreWhole() {
        val large = area("large", 3)
        val wide = area("wide", 2, zoom = 12, heights = 10) // its heights are trunk tiles, over several blocks each
        val squares = (0 until 5).flatMap { y -> (0 until 5).map { Square(X - 1 + it, Y - 1 + y) } } // with those its margin reaches
        val keys = squares.flatMap(::blocksOf) + squares.map { BlockKey(BlockLayer.ELEVATION, 10, it.x shr 1, it.y shr 1) }.distinct()
        val seen = HashSet<Set<Square>>()
        for (seed in 1..6) {
            val r = Random(seed)
            val p = Phone(listOf(large, wide))
            keys.forEach { p.put(it) }
            repeat(250) { step ->
                repeat(r.nextInt(1, 4)) {
                    val k = keys[r.nextInt(keys.size)]
                    when (r.nextInt(10)) {
                        in 0..2 -> p.drop(k)
                        in 3..5 -> p.put(k)
                        6 -> tileOf(k, r).let { (z, x, y) -> p.land(k, z, x, y) }
                        7, 8 -> tileOf(k, r).let { (z, x, y) -> p.evict(k, z, x, y) }
                        else -> { if (r.nextInt(6) == 0) { p.records = if (p.records.size == 2) listOf(large) else listOf(large, wide) } }
                    }
                }
                p.later()
                val afresh = p.afresh()
                val at = "seed $seed step $step"
                val s = squares[r.nextInt(squares.size)]
                if (r.nextBoolean()) assertEquals(afresh.missing(s), p.now.missing(s), at)
                for (a in p.records) {
                    val whole = afresh.of(a, wait = true).squares
                    seen += whole
                    assertEquals(s in whole, p.now.has(a, s, wait = true), at)
                    if (r.nextBoolean()) { assertEquals(whole, p.now.of(a, wait = true).squares, at); assertEquals(whole, p.before.of(a, wait = true).squares, at) }
                }
            }
        }
        assertTrue(seen.size > 100, "${seen.size} different answers")
    }

    /** The made-up store of step `whole-blocks` in small: some 27,000 blocks, 85 of 100 of its rows there. */
    @Test
    fun aRouteAndASearchLookAtTheirOwnBlocksOfALargeArea() {
        val side = 40
        val r = area("large", side)
        val held = (0 until side * side * 85 / 100).map { Square(X + it % side, Y + it / side) }
        fun phone() = Phone(listOf(r)).also { p -> held.flatMap(::blocksOf).forEach { p.tiles[it] = BlockTiles.whole(it, it.holds) } }
        val way = (5..12).map { Square(X + it, Y + 6) }
        fun first(p: Phone, w: WholeBlocks) = p.picks { way.forEach { assertEquals(emptySet(), w.missing(it)) } }
        fun Phone.tile() = Square(X + 9, Y + 6).let { s -> drop(blocksOf(s)[3]); put(blocksOf(s)[3]); later() }

        val old = phone()
        val oldFirst = old.picks { assertTrue(way.all { it in old.before.of(r, wait = true).squares }) }
        old.tile()
        val oldAgain = old.picks { assertTrue(way.all { it in old.before.of(r, wait = true).squares }) }

        val new = phone()
        val newFirst = new.picks { assertTrue(way.all { new.now.has(r, it, wait = true) == true }) } + first(new, new.now)
        new.tile()
        val newAgain = new.picks { assertTrue(way.all { new.now.has(r, it, wait = true) == true }) }
        val count = new.picks { assertEquals(old.before.of(r, wait = true).squares, new.now.of(r, wait = true).squares) }
        new.tile()
        val corrected = new.picks { assertEquals(held.size, new.now.of(r, wait = true).squares.size) }
        assertTrue(oldFirst > 20_000 && oldAgain > 20_000, "$oldFirst, $oldAgain")
        assertEquals(17 * way.size, newFirst)
        assertEquals(17, newAgain)
        assertTrue(count < oldFirst, "$count")
        assertEquals(17, corrected)
    }

    @Test
    fun callersAtOnceShareOneCount() {
        val r = area("large", 12)
        val p = Phone(listOf(r))
        (0 until 144).map { Square(X + it % 12, Y + it / 12) }.flatMap(::blocksOf).forEach { p.tiles[it] = BlockTiles.whole(it, it.holds) }
        val found = java.util.Collections.synchronizedList(ArrayList<Int>())
        List(6) { Thread { found += p.now.of(r, wait = true).squares.size }.apply { start() } }.forEach { it.join() }
        assertEquals(1, found.toSet().size, "$found")
        assertTrue(found.first() >= 144)
        assertEquals(p.now.all(r).size.toLong(), p.now.looks.get(), "each block once")
        assertTrue((p.now.json()["waits"] as Map<*, *>).size in 1..6, "the wait of each that waited")
    }

    /** The UI's thread is told that a block is not known, never that it is not there, and what was known while it is looked at again. */
    @Test
    fun theUiThreadIsToldWhatIsNotKnownYet() {
        val r = area("large", 2)
        val s = Square(X, Y)
        val p = Phone(listOf(r))
        blocksOf(s).forEach { p.put(it) }
        val later = ArrayList<() -> Unit>()
        fun run() = later.toList().also { later.clear() }.forEach { it() }
        val w = WholeBlocks(p.picks::block, { p.picks.generation }, { p.records }, { p.clock }, { later += it }, { p.picks.groundOf(it.x, it.y) })
        repeat(2) { assertNull(w.has(r, s, wait = false)); assertNull(w.known(r)) }
        assertEquals(2, later.size, "one look at the block, one count")
        run()
        assertEquals(true, w.has(r, s, wait = false))
        assertEquals(setOf(s), w.known(r)?.squares)
        assertTrue(later.isEmpty())
        p.drop(blocksOf(s)[0])
        assertEquals(true, w.has(r, s, wait = false))
        run()
        assertEquals(false, w.has(r, s, wait = false))
        assertEquals(false, w.has(r, Square(X + 100, Y), wait = true), "nothing is asked for there")
    }

    /** An evicted tile makes its block, and no other, looked at again. */
    @Test
    fun anEvictedTileIsMissedInAnAnswerThatWasKept() {
        val r = area("large", 2)
        val p = Phone(listOf(r))
        val (s, other) = Square(X, Y) to Square(X + 1, Y)
        (blocksOf(s) + blocksOf(other)).forEach { p.put(it) }
        assertTrue(p.now.has(r, s, wait = true) == true && p.now.has(r, other, wait = true) == true)
        val looks = p.now.looks.get()
        p.evict(blocksOf(s)[0], 14, s.x * 8 + 4, s.y * 8 + 4)
        assertEquals(false, p.now.has(r, s, wait = true))
        assertEquals(setOf("area:large"), p.now.missing(s))
        assertEquals(true, p.now.has(r, other, wait = true))
        assertEquals(looks + 1, p.now.looks.get())
    }

    /** A look behind that fails ends no thread and leaves nobody waiting; what it was for is looked at again. */
    @Test
    fun aLookBehindThatFailsIsMadeAgain() {
        val r = area("large", 2)
        val s = Square(X, Y)
        val p = Phone(listOf(r))
        blocksOf(s).forEach { p.put(it) }
        var broken = true
        var noThread = false
        val later = ArrayList<() -> Unit>()
        val told = ArrayList<Throwable>()
        fun run() = later.toList().also { later.clear() }.forEach { it() }
        val w = WholeBlocks({ if (broken) error("closed") else p.picks.block(it) }, { p.picks.generation }, { p.records }, { p.clock }, { if (noThread) throw OutOfMemoryError("no thread"); later += it }, { p.picks.groundOf(it.x, it.y) }, { told += it })
        fun ask() { assertNull(w.has(r, s, wait = false)); assertNull(w.known(r)) }
        ask()
        run() // throws nothing
        assertEquals(2, told.size)
        assertEquals(2L, w.json()["failures"])
        noThread = true
        ask()
        assertEquals(4, told.size)
        noThread = false
        assertFailsWith<IllegalStateException>("who waits hears of it") { w.has(r, s, wait = true) }
        assertFailsWith<IllegalStateException> { w.of(r, wait = true) }
        broken = false
        ask()
        assertEquals(2, later.size, "looked at again")
        run()
        assertEquals(true, w.has(r, s, wait = false))
        assertEquals(setOf(s), w.known(r)?.squares)
    }

    /** Who waits while the count of another fails counts by itself. */
    @Test
    fun whoWaitsForACountThatFailsGetsAnAnswer() {
        val r = area("large", 2)
        val s = Square(X, Y)
        val p = Phone(listOf(r))
        blocksOf(s).forEach { p.put(it) }
        val (begun, go) = CountDownLatch(1) to CountDownLatch(1)
        val first = AtomicBoolean(true)
        val told = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val w = WholeBlocks(
            { if (first.getAndSet(false)) { begun.countDown(); go.await(); error("closed") } else p.picks.block(it) },
            { p.picks.generation }, { p.records }, { p.clock }, { Thread(it).start() }, { p.picks.groundOf(it.x, it.y) }, { told += it },
        )
        assertNull(w.known(r))
        assertTrue(begun.await(30, TimeUnit.SECONDS))
        var found: Set<Square>? = null
        val waits = Thread { found = w.of(r, wait = true).squares }.apply { start() }
        val end = System.nanoTime() + 30_000_000_000
        while (waits.state != Thread.State.BLOCKED && System.nanoTime() < end) Thread.sleep(1)
        assertEquals(Thread.State.BLOCKED, waits.state, "it waits for the count at work")
        go.countDown()
        waits.join(30_000)
        assertEquals(setOf(s), found)
        while (told.isEmpty() && System.nanoTime() < end) Thread.sleep(1)
        assertEquals(1, told.size)
    }

    @Test
    fun aGroundsNumberMovesWithItsOwnTilesAlone() {
        val p = Phone(listOf(area("large", 2)))
        val s = Square(X, Y)
        fun here() = p.picks.groundOf(s.x, s.y)
        fun moved(what: String, moves: Boolean = true, change: () -> Unit) { val was = here(); change(); if (moves) assertNotEquals(was, here(), what) else assertEquals(was, here(), what) }
        moved("its map block") { p.put(blocksOf(s)[0]) }
        moved("a height block over it") { p.put(blocksOf(s)[16]) }
        moved("a loose tile") { p.land(blocksOf(s)[0], 14, s.x * 8 + 7, s.y * 8) }
        moved("a loose tile that went") { p.evict(blocksOf(s)[0], 14, s.x * 8 + 7, s.y * 8) }
        moved("a height tile wider than it") { p.put(BlockKey(BlockLayer.ELEVATION, 10, s.x shr 1, s.y shr 1)) }
        moved("another square", moves = false) { blocksOf(Square(X + 1, Y)).forEach { p.put(it) } }
        moved("other areas") { p.records = p.records + area("more", 1) }
        moved("the records are read") { p.picks.reconsider() }
        // While the index loads a pick may stay for a moment after its tile went, and its ground is looked at again when it does not.
        p.loading = true
        val k = blocksOf(s)[0]
        assertTrue(p.picks.block(k).parts.isNotEmpty())
        p.tiles -= k
        p.picks.indexChanged("src/osm/11/${s.x}/${s.y}.pbf", false)
        val at = here()
        p.picks.block(k)
        p.later()
        assertNotEquals(at, here())
        assertTrue(p.picks.block(k).parts.isEmpty())
    }
}
