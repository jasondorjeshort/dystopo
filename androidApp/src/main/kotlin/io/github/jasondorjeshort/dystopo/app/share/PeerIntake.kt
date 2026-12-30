package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.TileCover
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.IdentityHashMap

/** T586: one answer of the other phone. */
internal class PeerReply(val status: Int, val contentType: String, val body: ByteArray) {
    fun number(name: String): Long? = contentType.split(';').drop(1).map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')?.toLongOrNull()
}

/**
 * T586, the receiving side: gets one area of the other phone ([PeerBlocks]) into [store], block by block, the area's record first. The other phone is
 * not trusted: a block is written only when its file, each tile's checksum and kind, its place and its depth are what was asked for, when it lies where
 * the area wants it, and under names made here ([PeerNames]). What of it is worth keeping beside the copies that are here is [BlockPlan]'s to say.
 * Nothing is saved, the record neither, before the list, the area's size and one whole block have passed: a bad offer leaves nothing behind.
 *
 * A cut is waited out ([WAITS], for [PATIENCE_MS] after the last answer) and the block goes on at the byte it had reached. A later [run] asks only
 * for what is not here yet. One thread.
 */
internal class PeerIntake(
    private val store: BlockStore,
    /** Asks the other phone; an [IOException] is waited out, anything else ends the transfer. */
    private val get: (path: String) -> PeerReply,
    private val host: Host,
    private val now: () -> Long = System::currentTimeMillis,
    /** Milliseconds that only go forward, for the patience. */
    private val ticks: () -> Long = { System.nanoTime() / 1_000_000 },
    private val rest: (Long) -> Unit = Thread::sleep,
    private val cancelled: () -> Boolean = { false },
) {
    /** What the rest of the app says and does. */
    interface Host {
        /** The area is on the list from here on; throws [PeerRefused] when it may not be, and then nothing was written. */
        fun begin(record: PeerRecord, listing: PeerListing): Place

        /** What the areas want now; [Lists.wanted] null while the list cannot be read. */
        fun lists(): Lists

        /** What this phone's own source gives of [layer]; null: it has none. */
        fun offer(layer: BlockLayer): SourceOffer?
    }

    class Place(val id: String, val area: AreaOfInterest, val names: PeerNames)

    /**
     * [own]: what one area keeps; of an opened file's area ([io.github.jasondorjeshort.dystopo.app.packs.FileAreas]) its blocks, on the list or while another
     * takes its place, so that nothing that arrives deletes them. [givenUp]: a copy that the area in the file's place is to delete, and nobody else.
     */
    class Lists(val wanted: BlockSet?, val generation: Long, val givenUp: (BlockCopy) -> Boolean = { false }, val own: (areaId: String) -> BlockSet?)

    enum class Reason { DONE, CUT, CANCELLED, GONE, FULL, DISK, CODE, REFUSED }

    /** [whole]: nothing the area asks for lacks here. [why] is a sentence for [Reason.REFUSED]. */
    class End(val reason: Reason, val whole: Boolean, val place: Place?, val why: String? = null)

    @Volatile var totalBytes = 0L
        private set
    @Volatile var doneBytes = 0L
        private set
    @Volatile var blocks = 0
        private set
    @Volatile var blocksDone = 0
        private set

    /** Blocks written, already here, no longer the other phone's, and refused by a check. */
    @Volatile var written = 0
        private set
    @Volatile var held = 0
        private set
    @Volatile var missing = 0
        private set
    @Volatile var bad = 0
        private set
    @Volatile var lastBad: String? = null
        private set
    @Volatile var cuts = 0
        private set
    /** The bytes of blocks that crossed the link. */
    @Volatile var received = 0L
        private set

    /** The other phone does not answer now and is asked again. */
    @Volatile var waiting = false
        private set

    private class Stop(val reason: Reason, message: String? = null) : Exception(message)

    private var place: Place? = null
    private var asked: BlockSet = BlockSet.EMPTY

    /** The record as it came with the first block, until that block has been looked at. */
    private var recordJson: ByteArray? = null
    private var answeredAt = 0L

    fun run(token: String): End {
        answeredAt = ticks()
        return try {
            transfer("/peer/areas/$token")
            End(Reason.DONE, isWhole(), place)
        } catch (e: Stop) {
            End(e.reason, false, place, e.message)
        } catch (e: PeerRefused) {
            End(Reason.REFUSED, false, place, e.message)
        } catch (e: ShareClient.WrongCodeException) {
            End(Reason.CODE, false, place)
        } catch (e: IOException) {
            End(Reason.DISK, false, place, e.message) // the link's are waited out in [ask]
        } catch (e: OutOfMemoryError) { // what was sent did not fit; it is let go by now
            End(Reason.REFUSED, false, place, UNUSABLE)
        } finally {
            waiting = false
            doneBytes = finishedBytes // a block that did not come whole is not kept
        }
    }

    private fun transfer(path: String) {
        val reply = ask("$path/blocks?blocks=1")
        if (reply.status == 404) throw PeerRefused(NOT_THERE)
        if (reply.status != 200) throw PeerRefused("The other phone answered with an error (HTTP ${reply.status}).")
        if (reply.body.size > PeerBlocks.MAX_LIST) throw PeerRefused(UNUSABLE)
        var listing = try {
            PeerListing.parse(reply.body.decodeToString())
        } catch (e: IllegalArgumentException) {
            throw PeerRefused(UNUSABLE)
        }
        if (listing.items.isEmpty()) throw PeerRefused(NOT_THERE)
        totalBytes = listing.items.sumOf { it.bytes }
        blocks = listing.items.size
        // The small ones above first: the area is seen on the map early, and the record comes with the first of them.
        for (item in listing.items.sortedBy { !it.key.isTrunk }) {
            checkStop()
            if (place != null) {
                val wanted = asked.depth(item.key)
                if (wanted == null) continue // not of this area: not asked for, and no longer counted
                if (isHere(item, wanted)) { held++; step(item); continue }
            }
            val file = fetch(path, item, place == null)
            val tiles = file?.let { checked(item, it) }
            if (tiles != null && place == null) {
                listing = begin(recordJson!!, listing)
                totalBytes = listing.items.sumOf { it.bytes }
                blocks = listing.items.size
            }
            val wanted = asked.depth(item.key)
            when {
                file == null -> missing++
                tiles == null -> Unit // counted as it was refused
                wanted == null -> continue // the first one, which brought the record: it lies beside the area, and no step of it counts
                isHere(item, wanted) -> held++ // the first one, asked for the record's sake
                else -> keep(item, file, tiles)
            }
            step(item)
        }
        if (place == null) throw PeerRefused(if (bad > 0) UNUSABLE else NOT_THERE)
    }

    private fun step(item: PeerListing.Item) {
        blocksDone++
        finishedBytes += item.bytes
        doneBytes = finishedBytes
    }

    private var finishedBytes = 0L

    private fun checkStop() {
        if (cancelled()) throw Stop(Reason.CANCELLED)
        place?.let { p -> if (host.lists().let { it.wanted != null && it.own(p.id) == null }) throw Stop(Reason.GONE) }
    }

    /** The file of [item], in as many pieces as it takes; null when the other phone has it no longer. */
    private fun fetch(path: String, item: PeerListing.Item, record: Boolean): ByteArray? {
        val out = ByteArrayOutputStream()
        var total = -1L
        val key = item.key
        while (out.size().toLong() != total) {
            val first = record && out.size() == 0
            val r = ask("$path/block/${key.layer.route}/${key.z}/${key.x}/${key.y}?blocks=1&tag=${item.tag}&from=${out.size()}&len=${PeerBlocks.CHUNK}" + if (first) "&record=1" else "")
            if (r.status == 404 || r.status == 409) return null
            if (r.status != 206) throw PeerRefused("The other phone answered with an error (HTTP ${r.status}).")
            val n = if (first) r.number("record")?.takeIf { it in 1..minOf(r.body.size.toLong(), PeerBlocks.MAX_RECORD.toLong()) }?.toInt() ?: throw PeerRefused(UNUSABLE) else 0
            val size = r.number("total") ?: -1L
            val got = r.body.size - n
            if (r.number("first") != out.size().toLong() || total >= 0 && size != total || size !in 1..PeerBlocks.MAX_BLOCK || got == 0 || out.size() + got > size) return null.also { refused(item, "a piece that does not follow") }
            // The size in the list, by which the budget and the room were asked: an estimate where the block lies in a file with others.
            if (size > 2 * item.bytes + SLACK || received - out.size() + size > totalBytes + totalBytes / 4 + 16 * SLACK) return null.also { refused(item, "$size bytes, not ${item.bytes}") }
            total = size
            if (first) recordJson = r.body.copyOfRange(0, n)
            out.write(r.body, n, got)
            received += got
            doneBytes = finishedBytes + minOf(item.bytes, out.size().toLong())
            checkStop()
        }
        return out.toByteArray()
    }

    /** Puts the area on the list; what of [listing] is of its ground, which is all that will be fetched. */
    private fun begin(json: ByteArray, listing: PeerListing): PeerListing {
        val record = try {
            PeerRecord.parse(json.decodeToString())
        } catch (e: NeedsNewerApp) {
            throw PeerRefused(NeedsNewerApp.USER_SENTENCE)
        } catch (e: RuntimeException) {
            throw PeerRefused(UNUSABLE)
        }
        // The cover at z8 first: it is cheap whatever was sent, and what comes after it grows by it.
        if (TileCover.of(record.area, 8).size > MAX_SQUARES) throw PeerRefused(UNUSABLE)
        fun wantedOf(a: AreaOfInterest) = Blocks.wanted(listOf(AreaAsk.of(a)), Blocks.ELEVATION_TOP)
        val wanted = wantedOf(record.area)
        // More than a list can name is no area that a phone shares, and the loop here would walk all of it at every start.
        if (BlockLayer.entries.sumOf { wanted.blocks(it).toLong() + wanted.trunkTiles(it) } > PeerBlocks.MAX_ITEMS) throw PeerRefused(UNUSABLE)
        val its = PeerListing(listing.sources, listing.items.filter { wanted.depth(it.key) != null })
        if (its.items.isEmpty()) throw PeerRefused(UNUSABLE)
        val p = host.begin(record, its)
        asked = if (p.area == record.area) wanted else wantedOf(p.area)
        place = p
        return its
    }

    /** One answer, whatever its status. */
    private fun ask(path: String): PeerReply {
        var tries = 0
        while (true) {
            checkStop()
            val failed = try {
                return get(path).also { answeredAt = ticks(); waiting = false }
            } catch (e: IOException) {
                e
            }
            if (tries == 0) cuts++
            val wait = WAITS.getOrElse(tries++) { WAITS.last() }
            if (ticks() - answeredAt + wait > PATIENCE_MS) throw Stop(Reason.CUT, failed.message)
            waiting = true
            var left = wait
            while (left > 0) {
                checkStop()
                rest(minOf(left, SLICE_MS))
                left -= SLICE_MS
            }
        }
    }

    private fun clock() = BlockClock(now(), BlockClock.WRITTEN_MS)

    /** The saved copies here but an opened file's, which goes with its own area: the areas read every one, whatever it is called. */
    private fun copies(key: BlockKey) = store.copies(key).filter { it.meta.origin == BlockOrigin.SOURCE || it.meta.origin == BlockOrigin.PEER }

    /** Whether a copy here is as deep, as good and as new as [item]. */
    private fun isHere(item: PeerListing.Item, wanted: Int): Boolean {
        val p = place!!
        val clock = clock()
        val meta = p.names.metaOf(item.source, p.id, clock)
        val date = meta.version.dataMs ?: clock.date(item.fetchedAtMs)
        return copies(item.key).map { it.copy }.any { c ->
            c.completeTo(minOf(wanted, item.depth)) && (c.dataset == meta.dataset && c.version.name != null && c.version.name == meta.version.name || c.rank >= item.rank && c.dateMs >= date)
        }
    }

    private fun refused(item: PeerListing.Item, why: String) {
        bad++
        lastBad = "${item.key}: $why"
    }

    /** The tiles of [file] and its rank; null (and counted) when anything of it is not what it should be. */
    private fun checked(item: PeerListing.Item, file: ByteArray): Checked? = try {
        val key = item.key
        val open = BlockFile.open({ at, n -> file.copyOfRange(at.toInt(), at.toInt() + n) }, file.size.toLong())
        require(open.key == key) { "another block, ${open.key}" }
        // One tile may stand for many places (open water): it is looked at once, but counted for each, as each is read.
        val seen = IdentityHashMap<ByteArray, Long>()
        var all = 0L
        val tiles = open.content().tiles.filterValues { it.counts }.mapValues { (i, t) ->
            val b = t.bytes ?: return@mapValues BlockTile.NONE
            all += seen.getOrPut(b) { requireNotNull(PeerBlocks.unpacked(key.layer, b)) { "tile $i is no ${key.layer.route} tile" } }
            require(all <= PeerBlocks.MAX_UNPACKED) { "tiles that unpack to more than any map's" }
            sourceTile(key.layer, b, t.schema)
        }
        Checked(tiles, open.rank, open.fetchedAtMs.coerceIn(0L, maxOf(now(), 0L)))
    } catch (e: Exception) { // a file made to be odd may fail anywhere in the reader
        refused(item, e.message ?: e.javaClass.simpleName)
        null
    } catch (e: OutOfMemoryError) {
        refused(item, "more than fits")
        null
    }

    private class Checked(val tiles: Map<Int, BlockTile>, val rank: Int, val fetchedAtMs: Long)

    /** [t] as a block for this phone. */
    private fun blockOf(item: PeerListing.Item, t: Checked): BlockContent {
        val key = item.key
        val c = BlockContent(key, place!!.names.metaOf(item.source, place!!.id, clock()), t.fetchedAtMs, t.tiles)
        return when (key.layer) {
            BlockLayer.MAP -> c // its rank is counted from its tiles
            // A trunk tile's is how deep its source goes, a block's no more than it has.
            BlockLayer.ELEVATION -> BlockContent(key, c.meta, c.fetchedAtMs, t.tiles, minOf(t.rank, if (key.isTrunk) key.layer.deepest else c.depth ?: 0))
        }
    }

    private fun keep(item: PeerListing.Item, file: ByteArray, tiles: Checked) {
        val c = blockOf(item, tiles)
        val p = place!!
        val key = item.key
        val lists = host.lists()
        val plan = BlockPlan(
            lists.wanted, lists.generation, now(), copies = { k -> store.copies(k).map { it.copy }.filterNot(lists.givenUp) }, offer = { host.offer(it.layer) },
            ownWanted = lists.own, asked = asked, builtMs = BlockClock.WRITTEN_MS,
        )
        when (val act = plan.commit(key, BlockCopy("arrived", c.meta.dataset, c.depth, c.rank, c.meta.version, c.fetchedAtMs, BlockOrigin.PEER, p.id))) {
            is CommitAct.Commit -> {
                if (host.room() < file.size + BlockGather.MIN_ROOM) throw Stop(Reason.FULL)
                var unwanted = false
                var unread = false
                val kept = act.depth?.let(c::cut) ?: c
                val new = store.commit(kept, act.frees.map { it.id }) { h ->
                    unread = store.content(h) == null
                    // A Remove may have passed since the plan was asked. A list that cannot be read says nothing.
                    unwanted = host.lists().let { it.wanted != null && it.own(p.id) == null }
                    !unread && !unwanted
                }
                if (unwanted || unread) store.delete(new.id)
                if (unwanted) throw Stop(Reason.GONE)
                if (unread) throw IOException("a saved file could not be read back")
                written++
            }
            CommitAct.Wait -> throw Stop(Reason.DISK, "the list of areas cannot be read")
            CommitAct.Unwanted, is CommitAct.Worse -> held++
            CommitAct.Incomplete -> refused(item, "not all of it")
        }
    }

    private fun Host.room(): Long = store.root.absoluteFile.let { f -> generateSequence(f) { it.parentFile }.first { it.exists() }.usableSpace }

    /** As the loop judges it: an opened file's block, not given up, will do where this phone's source could bring another once the file goes. */
    private fun isWhole(): Boolean {
        val p = place ?: return false
        val givenUp = host.lists().givenUp
        return Blocks.wanted(listOf(AreaAsk.of(p.area))).walk().all { (key, depth) ->
            copies(key).any { it.copy.completeTo(depth) } ||
                store.copies(key).any { h -> h.meta.origin == BlockOrigin.FILE && h.copy.completeTo(depth) && !givenUp(h.copy) && host.offer(key.layer) != null }
        }
    }

    companion object {
        /** Before the first, second and third try after a cut, then again and again. */
        val WAITS = listOf(2_000L, 5_000L, 10_000L, 15_000L)
        const val PATIENCE_MS = 120_000L
        private const val SLICE_MS = 250L

        /** Squares of zoom 8 that an area may reach: a tenth of the world. */
        private const val MAX_SQUARES = 6_500

        /** By how much a small block may be larger than the list says. */
        private const val SLACK = 1L shl 20

        const val NOT_THERE = "The other phone no longer has this map area. Look again for what it has now."
        const val UNUSABLE = "The other phone sent something this phone cannot use."
    }
}
