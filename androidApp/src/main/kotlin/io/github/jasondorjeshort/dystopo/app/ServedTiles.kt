package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.mvt.LineLabels
import java.util.zip.CRC32

/**
 * T565b: which copy answered each tile the map drew lately, so that a copy that comes to the phone (a download running, an
 * update) redraws the tiles it changes and no others.
 *
 * MapLibre asks for a tile once and keeps it. [stale] finds the tiles in view whose copy is another now, and the caller makes
 * their source again at the same address: MapLibre then draws what it stored of each tile at once, asks with the tag it got
 * ([TileService.answer]), and draws again only the tiles that are not answered 304. (An answer's `max-age` does nothing: MapLibre
 * 11.13 did not ask again when it had passed, seen on the emulator.) While a download runs over the view this is done at most
 * every [REDRAW_MS]. Pure, thread-safe, tested (`ServedTilesTest`).
 *
 * T568: [sizeOf] is the stored size of the browsed elevation tile z/x/y of a copy, from the store's index; T572a: its checksum where it lies in a block (`HeldReader.stamp`).
 */
class ServedTiles(private val keep: Int = 400, private val sizeOf: (copy: String, z: Int, x: Int, y: Int) -> Any? = { _, _, _, _ -> null }) {
    data class Tile(val kind: String, val z: Int, val x: Int, val y: Int)
    /** What a tile was made from: nothing the phone held at its zoom, a map (the overview too), an area, or a tile kept from looking at the map online. */
    enum class Of { NOTHING, MAP, AREA, BROWSED }

    /**
     * The copy ([HeldTile.copy], null: none) behind a tile, or behind one of the elevation tiles a contour or shade tile is made from.
     * T602: [at], a browsed one's tile z/x/y, for [mapsOwn].
     * T568: [beside] the tile's own ground, where some cells of each neighbour are read: only an area's coming or going counts there.
     * [ticks]: the elevation tile only turns a vector tile's cliff ticks, and waits for the end of a download ([stale]).
     */
    data class Copy(val id: String?, val of: Of, val at: Triple<Int, Int, Int>? = null, val beside: Boolean = false, val ticks: Boolean = false)

    /** Browsed elevation tiles compared with the map's own at that place ([mapOf]), by [sameKey]: the map's copy with the same bytes, "" for none. */
    private val sameBytes = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > keep
    }

    /** By copy, stored size and tile: one written again under its copy's name (a view's tile sharpened to the map's own) is compared again. */
    private fun sameKey(copy: String, z: Int, x: Int, y: Int) = "$copy~${sizeOf(copy, z, x, y)}/$z/$x/$y"

    /** The browsed elevation tile z/x/y of [copy] has the very bytes of [map]'s: whichever answers, the same is drawn, and [mapOf] knows it. */
    fun sameAsMap(copy: String, z: Int, x: Int, y: Int, map: String) {
        val key = sameKey(copy, z, x, y)
        synchronized(this) { sameBytes[key] = map }
    }

    /** The map whose very bytes the browsed elevation tile z/x/y of [copy] has, or null: [compare]d once (it reads both), whoever fetched the tile. */
    fun mapOf(copy: String, z: Int, x: Int, y: Int, compare: () -> String?): String? {
        val key = sameKey(copy, z, x, y) // before the bytes are read: one written meanwhile is compared again
        synchronized(this) { sameBytes[key] }?.let { return it.ifEmpty { null } }
        val map = compare()
        synchronized(this) {
            sameBytes[key] = map.orEmpty()
            compared++
        }
        return map
    }

    /**
     * The browsed elevation tile of copy [c] has the very bytes of the map's there, as a map's edge tiles stored whole do. Compared here,
     * on the look's thread, since any reader may have fetched it, not only the fetch behind. By the copy's own tile, not by its place
     * among the copies of the tile made from it: which tiles those are, and in what order, is their maker's affair.
     */
    fun mapsOwn(c: Copy, held: HeldTiles): Boolean {
        val (z, x, y) = c.at ?: return false
        val h = held.find(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.DEM, z, x, y)?.takeIf { it.how == HeldTile.How.BROWSED && it.copy == c.id } ?: return false
        return mapOf(h.copy, z, x, y) { held.mapElevation(z, x, y)?.takeIf { m -> h.bytes?.contentEquals(m.bytes!!) == true }?.copy } != null
    }

    /** Browsed tiles read with the map's to compare them, since the start. */
    private var compared = 0L

    /** Browsed tiles asked about by [knownMapsOwn] and not compared yet. */
    private val toCompare = LinkedHashSet<Copy>()

    /**
     * T568: [mapsOwn] as far as it is known, for a tile the map asks for: nothing is read here. One not compared yet is not the map's, and
     * [compareAsked] compares it for the asks after this one.
     */
    fun knownMapsOwn(h: HeldTile): Boolean {
        if (h.how != HeldTile.How.BROWSED) return false
        val key = sameKey(h.copy, h.z, h.x, h.y)
        return synchronized(this) {
            val known = sameBytes[key]
            if (known == null && toCompare.size < keep) toCompare += copyOf(h)
            !known.isNullOrEmpty()
        }
    }

    /** T568: compares what [knownMapsOwn] was asked about, on the look's thread, each tile once. */
    fun compareAsked(held: HeldTiles) {
        val asked = synchronized(this) { toCompare.toList().also { toCompare.clear() } }
        for (c in asked) runCatching { mapsOwn(c, held) }
    }

    /**
     * The copy the phone's tile [h] is (null: it holds none). A browsed one keeps its own name though it has the map's bytes: renamed,
     * a tile noted with it before the two were compared would read as changed, and its source was made again for nothing.
     */
    fun copyOf(h: HeldTile?): Copy = when {
        h == null -> Copy(null, Of.NOTHING)
        h.how == HeldTile.How.BROWSED -> Copy(h.copy, Of.BROWSED, Triple(h.z, h.x, h.y))
        h.ofMap || h.clipped || h.how == HeldTile.How.OVERVIEW -> Copy(h.copy, Of.MAP)
        else -> Copy(h.copy, Of.AREA)
    }

    private class Answer(val copies: List<Copy>, val fetched: Boolean, val at: Long) {
        /** Since when it waits for a refresh said to be coming; 0: it does not. */
        @Volatile var waitsSince = 0L

        /** T568: its source was made again since, and it was not asked for ([madeAgain]). */
        @Volatile var passed = false

        /** The elevation its ticks were last seen to wait for ([ticksMovedAt]). */
        @Volatile var ticks: List<String?>? = null

        fun waits(now: Long): Boolean {
            if (waitsSince == 0L) waitsSince = now
            return now - waitsSince in 0 until WAIT_MS
        }
    }

    private val answers = object : LinkedHashMap<Tile, Answer>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Tile, Answer>?) = size > keep
    }

    /** Tiles answered 304, and tiles [stale] found, since the start (`GET /holdings` `picks`). */
    var unchanged = 0L
        private set
    var redrawn = 0L
        private set

    /** The last [stale] left a tile in view to the refresh that is coming for it. */
    var waiting = false
        private set

    /** How long the vector tiles the last [stale] found had waited there (ticks, or for a refresh that did not come): their refresh waits that much less for its view. At most [WAIT_MS]: one out of view meanwhile counts as waiting all along. */
    @Volatile var vectorsWaited = 0L
        private set

    /** When [stale] last saw elevation land under a tile whose ticks wait. */
    @Volatile private var ticksMovedAt = 0L

    /** A tile that waited has left the view: [stale] is to be asked again once the view moves, though nothing else changed. */
    var leftView = false
        private set

    /**
     * [tile] was answered from [copies]. [fetched]: it asked the network itself for each elevation tile it needed, so where it has none
     * it needed none, or missed it and is made again once that comes (`OnlineService.demFailed`).
     */
    @Synchronized
    fun note(tile: Tile, copies: List<Copy>, fetched: Boolean = false, at: Long = clock()) {
        answers[tile] = Answer(copies, fetched, at)
    }

    @Synchronized
    fun same() {
        unchanged++
    }

    /** T568: when the source of a kind began to load the tiles it is about to be replaced with; until [aheadOver]. */
    private val ahead = HashMap<String, Long>()

    /** T568: the source of [kind] is loaded ahead of its change from [at] on ([io.github.jasondorjeshort.dystopo.app.online.CoveredOsmRefresh], [io.github.jasondorjeshort.dystopo.app.online.SeamlessDemRefresh]). */
    @Synchronized
    fun loadingAhead(kind: String, at: Long = clock()) {
        ahead[kind] = at
    }

    /** T568: the change [loadingAhead] was for is done, or given up. */
    @Synchronized
    fun aheadOver(kind: String) {
        ahead.remove(kind)
    }

    /**
     * The sources of [kinds] were made again at [at]. MapLibre asks for the tiles it draws, and each is noted anew. One it did not ask
     * for it may no longer draw, or may have taken from its store, unasked: which of the two is not told, so the note stays. From then on
     * it counts only what an area brings or takes away ([stale]): a browsed tile that lands has its own refresh, and one for a tile
     * nobody draws would be for nothing (T602). The price is one refresh for a tile that is drawn no more and whose area changes in the view.
     * What was asked for since the source began to load ahead ([loadingAhead]) is noted by that, and counts in full.
     */
    @Synchronized
    fun madeAgain(kinds: Collection<String>, at: Long) {
        for ((t, a) in answers) if (t.kind in kinds && a.at < minOf(at, ahead[t.kind] ?: at)) a.passed = true
    }

    /**
     * The tiles [inView] that [now] answers from another copy; each is told once. A tile that changed only by browsed tiles that
     * landed is left alone while [coming] says a refresh of its kind's source is on its way: that one draws it, and what it
     * did not ask for again is found by the look after it ([waiting]). A refresh that is skipped, fails or never gets its turn (the
     * camera moves on and on) ends the wait after [WAIT_MS]. So one landing is drawn once, and none is left undrawn.
     * [mapsOwn]: the browsed copy that took a map's place has that map's very bytes: no change.
     *
     * T568: while [downloading] says an area is being fetched over the view, a vector tile whose ticks alone changed waits for its end,
     * or until none has landed under such tiles for [WAIT_MS] (a download without network, or busy elsewhere), then all at once: each elevation tile that lands would lay a frame over the map ([io.github.jasondorjeshort.dystopo.app.online.CoveredOsmRefresh]) for a few ticks.
     */
    fun stale(
        inView: (Tile) -> Boolean, coming: (kind: String) -> Boolean = { false }, at: Long = clock(), downloading: Boolean = false,
        mapsOwn: (Copy) -> Boolean = { false }, now: (Tile) -> List<Copy>,
    ): List<Tile> {
        val asked = synchronized(this) { answers.map { it.key to it.value } }
        val found = ArrayList<Change>()
        var left = false
        var later = false
        val ticked = ArrayList<Change>()
        for ((t, a) in asked) {
            if (!inView(t)) {
                if (a.waitsSince != 0L) later = true // its refresh may have been skipped: found once it is in view again
                continue
            }
            val n = now(t)
            if (n.all { it.id == null }) continue // no longer held: it stays drawn
            val changed = n.indices.filter { i ->
                val was = a.copies.getOrNull(i)
                was?.id != n[i].id && !((n[i].beside || a.passed) && n[i].of != Of.AREA && was?.of != Of.AREA) &&
                    !(n[i].of == Of.BROWSED && (a.fetched && was?.id == null || was?.of == Of.MAP && mapsOwn(n[i])))
            }
            // T568: with no area left the ticks' elevation is not looked up at all, so what turned them is past the end of [n].
            val turnedBack = a.copies.drop(n.size).any { it.ticks && it.id != null }
            if (changed.isEmpty() && !turnedBack) {
                a.waitsSince = 0L // drawn as it is held: it waits for nothing
                a.ticks = null
                continue
            }
            if (downloading && changed.all { i -> n[i].ticks || a.copies.getOrNull(i)?.ticks == true }) {
                val ticks = n.filter { it.ticks }.map { it.id }
                if (a.ticks != ticks) {
                    a.ticks = ticks
                    ticksMovedAt = at
                }
                ticked += Change(t, a.copies, n)
                if (a.waitsSince == 0L) a.waitsSince = at // looked for again if it leaves the view meanwhile
            } else if (!turnedBack && changed.all { i -> n[i].of == Of.BROWSED && a.copies.getOrNull(i)?.of != Of.AREA } && coming(t.kind) && a.waits(at)) left = true else found += Change(t, a.copies, n)
        }
        if (ticked.isNotEmpty() && at - ticksMovedAt in 0 until WAIT_MS) left = true else found += ticked
        val since = found.filter { it.tile.kind == "osm" }.mapNotNull { c -> asked.first { it.first == c.tile }.second.waitsSince.takeIf { it != 0L } }.minOrNull()
        vectorsWaited = if (since == null) 0L else (at - since).coerceIn(0L, WAIT_MS)
        synchronized(this) {
            waiting = left
            leftView = later
            for (c in found) answers.remove(c.tile)
            redrawn += found.size
            if (found.isNotEmpty()) {
                redraws++
                for (c in found) recent.addLast(linkedMapOf("redraw" to redraws, "at" to System.currentTimeMillis(), "tile" to "${c.tile.kind}/${c.tile.z}/${c.tile.x}/${c.tile.y}", "was" to c.was.map { it.id }, "now" to c.now.map { it.id }))
                while (recent.size > RECENT) recent.removeFirst()
            }
        }
        return found.map { it.tile }
    }

    private class Change(val tile: Tile, val was: List<Copy>, val now: List<Copy>)

    /** T602: how often [stale] found any, and the last tiles it found with the copy before and now: why the map's sources were made again. */
    private var redraws = 0L
    private val recent = ArrayDeque<Map<String, Any?>>()

    @Synchronized
    fun json(): Map<String, Any?> = linkedMapOf("kept" to answers.size, "passed" to answers.values.count { it.passed }, "unchanged" to unchanged, "redrawn" to redrawn, "redraws" to redraws, "waiting" to waiting, "compared" to compared, "recent" to recent.toList())

    companion object {
        /** Milliseconds for the notes' ages and waits: they only grow, whatever is done to the phone's clock. */
        fun clock(): Long = System.nanoTime() / 1_000_000

        /**
         * What a tile is noted with that was asked for when [was] answered it and made by when [now] did: a copy that took another's place
         * meanwhile may not be in it, so the one before. Where there was none, the tile fetched a browsed one itself, but an area's comes by
         * its download, and the tile may have been answered from a wider zoom: none, at the price of one redraw where the download took the
         * very tile the view fetched. Not so for [Copy.ticks]: [now] has what they were turned by.
         */
        fun sure(was: List<Copy>, now: List<Copy>): List<Copy> = now.mapIndexed { i, c -> was.getOrNull(i)?.takeIf { it.id != null || c.of == Of.AREA && !c.ticks } ?: c }

        /** The longest a tile waits for a refresh that is coming ([stale]): longer than a batch waits for its slow fetches and the map takes to draw it. */
        const val WAIT_MS = 30_000L

        /** The least time between two redraws while a download runs over the view. */
        const val REDRAW_MS = 8_000L

        /** Changes kept for [json]: a few views' worth. */
        private const val RECENT = 60

        /** The `ETag` of a tile answered from [copy] whose stored tiles have [sizes] (T572a: or checksums); T600: at a map's edge both copies' names and sizes, each apart. */
        fun tag(copy: String, sizes: List<Any>): String = "\"%08x\"".format(CRC32().apply { update("$copy ${sizes.joinToString(" ")}".toByteArray()) }.value)

        /** T568: the `ETag` of an answer that names no copy, to a map that has a tag; never one of [tag]'s, so the next ask is answered with bytes. */
        const val NO_TAG = "\"none\""

        /** T600: a tile's answer as MapLibre is given it: a vector tile's lake names on lines as points (T601), any other as it is. */
        fun body(kind: String, status: Int, bytes: ByteArray): ByteArray = if (kind == "osm" && status == 200) LineLabels.asPoints(bytes) else bytes
    }
}
