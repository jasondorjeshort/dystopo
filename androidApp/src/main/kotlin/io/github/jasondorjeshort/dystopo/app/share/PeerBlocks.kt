package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.RoadsRows
import io.github.jasondorjeshort.dystopo.app.areas.isWhole
import io.github.jasondorjeshort.dystopo.app.areas.keptAsk
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.TileAnswer
import io.github.jasondorjeshort.dystopo.app.blocks.isTile
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** T586: a refusal of what the other phone sent or of the transfer itself; [message] is the sentence shown. */
internal class PeerRefused(message: String) : Exception(message)

/**
 * T586: what two phones say to each other of a shared area. Inner routes of the sealed link, all with `blocks=1`, by which an asker says that
 * it takes blocks (one that does not say it is an older app):
 * - `GET /peer/areas`: `{"blocks": 1, "areas": [{"id": <token>, "bytes", "blocks", "detail", "dataMs", "whole"}]}`. Neither a name nor a place:
 *   the token is a salted hash that lasts as long as the sharing app runs.
 * - `GET /peer/areas/<token>/blocks`: [PeerListing], what lies where, asked only once the user taps Get.
 * - `GET /peer/areas/<token>/block/<layer>/<z>/<x>/<y>?tag=&from=&len=[&record=1]`: a piece of one block's file (`BlockFile`), 206 with
 *   `application/octet-stream; first=<offset>; total=<bytes>[; record=<n>]`. With `record=1` on a first piece the body begins with the [n] bytes of
 *   the area's record ([PeerRecord]): name and shape travel only together with tiles. 409: the block is no longer the one listed; 404: nothing there.
 */
internal object PeerBlocks {
    const val VERSION = 1

    /** The bytes one request asks for: small enough that the row moves on and that a cut costs little. */
    const val CHUNK = 1 shl 20
    const val MAX_BLOCK = 64L shl 20
    const val MAX_ITEMS = 200_000
    const val MAX_RECORD = 2 shl 20

    /** The largest list taken: [MAX_ITEMS] of them. */
    const val MAX_LIST = 24 shl 20

    /** What all tiles of one block may unpack to together, one that several places share counted for each: far more than any map's do. */
    const val MAX_UNPACKED = 256L shl 20

    /** The start of the source key of what another phone sent and this phone's own source does not have. */
    const val PHONE = "phone-"

    fun hash(text: String, bytes: Int = 8): String =
        Sha256().update(text.encodeToByteArray()).digest().take(bytes).joinToString("") { "%02x".format(it) }

    /** A dataset said without its name, which holds the address of a home server: two phones with one server recognise it, no other reads it. */
    fun sourceHash(dataset: String): String = hash("dystopo source\n$dataset")

    /** What travels of a dataset's own facts: whom to credit. */
    val CREDITS = listOf("credits", "licence")

    fun creditsOf(record: Map<*, *>): Map<String, String> =
        CREDITS.mapNotNull { k -> (record[k] as? String)?.takeIf { it.isNotBlank() && it.length <= 4096 }?.let { k to it } }.toMap()

    /** [bytes] as far as a map can use them: of the layer's kind and no larger unpacked than a block's tile may be. */
    fun usable(layer: BlockLayer, bytes: ByteArray): Boolean = unpacked(layer, bytes) != null

    /** What a [usable] tile takes once it is read, four bytes a point of a picture; null: it is not one. */
    fun unpacked(layer: BlockLayer, bytes: ByteArray): Long? {
        if (bytes.size > BlockFile.MAX_TILE || !isTile(layer, bytes)) return null
        if (layer == BlockLayer.ELEVATION) {
            val sides = (16..20 step 4).map { at -> (0 until 4).fold(0L) { n, i -> (n shl 8) or (bytes.getOrElse(at + i) { -1 }.toLong() and 0xff) } }
            return if (sides.all { it in 1L..MAX_SIDE }) sides[0] * sides[1] * 4 else null
        }
        if (!(bytes.size > 1 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())) return bytes.size.toLong()
        val open = runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readNBytesUpTo(BlockFile.MAX_TILE + 1) } }.getOrNull() ?: return null
        return open.size.toLong().takeIf { open.size <= BlockFile.MAX_TILE && !(open.size > 1 && open[0] == 0x1f.toByte() && open[1] == 0x8b.toByte()) && isTile(layer, open) }
    }

    private const val MAX_SIDE = 2048L

    private fun java.io.InputStream.readNBytesUpTo(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val b = ByteArray(1 shl 16)
        while (out.size() < max) {
            val n = read(b, 0, minOf(b.size, max - out.size()))
            if (n < 0) break
            out.write(b, 0, n)
        }
        return out.toByteArray()
    }
}

/** T586: the area's own record as it travels: its name and its shape with the zooms, nothing else of what this phone knows of it. */
internal class PeerRecord(val name: String, val area: AreaOfInterest) {
    fun json(): String = MiniJson.encode(linkedMapOf("name" to name, "area" to area.copy(name = null).json()))

    companion object {
        /** [NeedsNewerApp][io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp] and any other failure of the shape's own checks pass through. */
        fun parse(json: String): PeerRecord {
            val m = MiniJson.parseObject(json)
            @Suppress("UNCHECKED_CAST")
            val area = AreaOfInterest.parse(m["area"] as? Map<String, Any?> ?: throw IllegalArgumentException("no shape"))
            val name = (m["name"] as? String).orEmpty().filter { !it.isISOControl() }.trim().take(120)
            return PeerRecord(name.ifEmpty { "Map area" }, area.copy(name = null))
        }
    }
}

/** T586: what an area of the other phone is made of. Every number in it is the other phone's word: [parse] checks that it can be. */
internal class PeerListing(val sources: List<Source>, val items: List<Item>) {
    /** One delivery: [hash] is [PeerBlocks.sourceHash] of its dataset. */
    class Source(val layer: BlockLayer, val hash: String, val version: String?, val dataMs: Long?, val credits: Map<String, String>)

    class Item(val source: Source, val key: BlockKey, val depth: Int, val rank: Int, val bytes: Long, val fetchedAtMs: Long, val tag: String)

    fun json(): Map<String, Any?> {
        val at = sources.withIndex().associate { it.value to it.index }
        return linkedMapOf(
            "blocks" to PeerBlocks.VERSION,
            "sources" to sources.map { s -> linkedMapOf("layer" to s.layer.route, "source" to s.hash, "version" to s.version, "dataMs" to s.dataMs, "credits" to s.credits) },
            "items" to items.map { listOf(at.getValue(it.source), it.key.z, it.key.x, it.key.y, it.depth, it.rank, it.bytes, it.fetchedAtMs, it.tag) },
        )
    }

    companion object {
        private val HASH = Regex("[0-9a-f]{16}")
        private val VERSION = Regex("[0-9A-Za-z._:+-]{1,64}")

        /** Throws [IllegalArgumentException] on anything that no phone would send. */
        fun parse(json: String): PeerListing {
            val m = MiniJson.parseObject(json)
            require(m["blocks"] == 1L || (m["blocks"] as? Number)?.toInt() == PeerBlocks.VERSION) { "the list is not of version ${PeerBlocks.VERSION}" }
            val sources = (m["sources"] as? List<*>).orEmpty().also { require(it.size <= 4096) { "too many sources" } }.map { s ->
                s as? Map<*, *> ?: throw IllegalArgumentException("a source")
                Source(
                    BlockLayer.entries.firstOrNull { it.route == s["layer"] } ?: throw IllegalArgumentException("a layer"),
                    (s["source"] as? String)?.takeIf(HASH::matches) ?: throw IllegalArgumentException("a source's hash"),
                    (s["version"] as? String)?.also { require(VERSION.matches(it)) { "a version" } },
                    (s["dataMs"] as? Number)?.toLong()?.also { require(it >= 0) { "a date" } },
                    PeerBlocks.creditsOf(s["credits"] as? Map<*, *> ?: emptyMap<String, Any?>()),
                )
            }
            val raw = m["items"] as? List<*> ?: throw IllegalArgumentException("no blocks")
            require(raw.size <= PeerBlocks.MAX_ITEMS) { "too many blocks" }
            val seen = HashSet<BlockKey>()
            val items = raw.map { e ->
                val l = e as? List<*> ?: throw IllegalArgumentException("a block")
                require(l.size >= 9) { "a block" }
                fun n(i: Int): Long = (l[i] as? Number)?.toLong() ?: throw IllegalArgumentException("a block's number")
                fun i(i: Int): Int = n(i).also { require(it in 0..Int.MAX_VALUE) { "a block's number" } }.toInt()
                val s = sources.getOrNull(i(0)) ?: throw IllegalArgumentException("a block of no source")
                require(i(1) <= s.layer.root) { "a block's zoom" }
                val key = BlockKey(s.layer, i(1), i(2), i(3))
                require(seen.add(key)) { "a block twice" }
                require(i(4) in key.z..key.holds && i(5) <= BlockFile.MAX_RANK && n(6) in 1..PeerBlocks.MAX_BLOCK && n(7) >= 0) { "a block's numbers" }
                Item(s, key, i(4), i(5), n(6), n(7), (l[8] as? String)?.takeIf(HASH::matches) ?: throw IllegalArgumentException("a block's tag"))
            }
            return PeerListing(sources, items)
        }
    }
}

/**
 * T586, the sharing side: the finished areas of this phone as [PeerBlocks] has it. An area is shared as far as its blocks are here; one that lies in a
 * mounted map's file alone, an opened file's own area (its record names the file, which stays here), peak names and the roads for long routes are not. Of a block goes what the area asks for and no deeper level, under a
 * record made for the way: neither the source's address nor whose area it was.
 */
internal class PeerShelf(
    private val store: () -> BlockStore,
    private val records: () -> List<Areas.Record>,
    private val salt: String = PeerBlocks.hash(ShareGate.randomBytes(16).joinToString(",")),
    /** A copy that goes soon, its file's area being updated from the source: not offered. */
    private val givenUp: (BlockCopy) -> Boolean = { false },
) {
    /** One block to send: [held] down to [depth]. */
    private class Piece(val item: PeerListing.Item, val held: BlockStore.Held)

    private class Listed(val from: Any, val listing: PeerListing, val pieces: Map<BlockKey, Piece>, val whole: Boolean, val dataMs: Long?)

    private val listed = HashMap<String, Listed>()

    /** The last blocks encoded: a block goes in several pieces. */
    private val encoded = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>?) = size > 3
    }

    fun token(id: String): String = PeerBlocks.hash("$salt\n$id")

    private fun shared(): List<Areas.Record> = records().filter { r -> r.pack == null && r.opaque == null && !Areas.peakNames(r) && !RoadsRows.routingOnly(r) && r.raise == null && r.isWhole }

    /** The rows of `/peer/areas`, by their tokens: not in the order of this phone's list. */
    fun rows(): List<Map<String, Any?>> = shared().mapNotNull { r ->
        val l = listing(r).takeIf { it.listing.items.isNotEmpty() } ?: return@mapNotNull null
        linkedMapOf("id" to token(r.id), "bytes" to l.listing.items.sumOf { it.bytes }, "blocks" to l.listing.items.size, "detail" to r.area.maxZoom, "dataMs" to l.dataMs, "whole" to l.whole)
    }.sortedBy { it["id"] as String }

    private fun record(token: String): Areas.Record? = shared().firstOrNull { token(it.id) == token }

    /** `/peer/areas/<token>/blocks`; null: no such area. */
    fun blocks(token: String): Map<String, Any?>? = record(token)?.let { listing(it).listing.json() }

    private fun listing(r: Areas.Record): Listed {
        val s = store()
        val from = listOf(r.area, s.changes)
        synchronized(listed) { listed[r.id]?.takeIf { it.from == from }?.let { return it } }
        val ask = keptAsk(r)!!
        val must = Blocks.wanted(listOf(ask))
        val sources = LinkedHashMap<List<Any?>, PeerListing.Source>()
        val pieces = LinkedHashMap<BlockKey, Piece>()
        var whole = true
        for ((key, depth) in Blocks.wanted(listOf(ask), Blocks.ELEVATION_TOP).walk()) {
            val held = s.copies(key).filter { it.meta.origin != BlockOrigin.PACK && it.meta.origin != BlockOrigin.UNKNOWN && !givenUp(it.copy) }
            val pick = BlockPick.pick(held.map { it.copy }, depth)?.copy?.takeIf { it.completeTo(depth) }
            val h = pick?.let { p -> held.firstOrNull { it.id == p.id } }
            if (h == null) {
                if (must.depth(key) != null) whole = false
                continue
            }
            val m = h.meta
            val source = sources.getOrPut(listOf(key.layer, m.dataset, m.version, PeerBlocks.creditsOf(m.record))) {
                PeerListing.Source(key.layer, PeerBlocks.sourceHash(m.dataset), m.version.name, m.version.dataMs, PeerBlocks.creditsOf(m.record))
            }
            val bytes = if (h.inTrunkFile) AreaManifest.estimate(key.layer.route, key.z) else s.bytesOf(h, to = depth)
            pieces[key] = Piece(PeerListing.Item(source, key, depth, pick.rank, bytes.coerceIn(1, PeerBlocks.MAX_BLOCK), h.fetchedAtMs, PeerBlocks.hash("$salt\n${h.id}\n$depth")), h)
        }
        val roots = pieces.values.filter { !it.item.key.isTrunk && it.item.key.layer == BlockLayer.MAP }.ifEmpty { pieces.values }
        return Listed(from, PeerListing(sources.values.toList(), pieces.values.map { it.item }), pieces, whole, roots.minOfOrNull { it.item.source.dataMs ?: it.item.fetchedAtMs })
            .also { synchronized(listed) { listed[r.id] = it } }
    }

    /** `/peer/areas/<token>/block/...`: [sent] hears of the bytes of tiles that go. */
    fun block(token: String, layer: String?, zxy: List<Int?>, q: Map<String, String>, sent: (Int) -> Unit = {}): Response {
        fun no(why: String, status: Int) = Response.json(mapOf("error" to why), status)
        val r = record(token) ?: return no("no such area", 404)
        val key = runCatching { BlockKey(BlockLayer.entries.first { it.route == layer }, zxy[0]!!, zxy[1]!!, zxy[2]!!) }.getOrNull() ?: return no("not a block", 404)
        // The list as it was sent: a download here moves the store on under a long transfer, and what it did not touch goes on.
        val piece = (synchronized(listed) { listed[r.id] }?.takeIf { (it.from as List<*>)[0] == r.area } ?: listing(r)).pieces[key] ?: return no("not a block of the area", 404)
        if (q["tag"] != piece.item.tag) return no("another block now", 409)
        val file = bytesOf(piece) ?: return no("another block now", 409)
        val from = q["from"]?.toIntOrNull()?.takeIf { it >= 0 } ?: 0
        if (from >= file.size) return Response(416, "application/octet-stream; first=$from; total=${file.size}", ByteArray(0))
        val len = (q["len"]?.toIntOrNull() ?: PeerBlocks.CHUNK).coerceIn(1, PeerServe.MAX_CHUNK).coerceAtMost(file.size - from)
        val record = if (q["record"] == "1" && from == 0) PeerRecord(r.name, r.area).json().encodeToByteArray() else null
        sent(len)
        return Response(206, "application/octet-stream; first=$from; total=${file.size}" + (record?.let { "; record=${it.size}" } ?: ""), (record ?: ByteArray(0)) + file.copyOfRange(from, from + len))
    }

    /** The file of [p] for the way; null when it can no longer be read whole. */
    private fun bytesOf(p: Piece): ByteArray? = synchronized(encoded) {
        encoded[p.item.tag]?.let { return it }
        val key = p.item.key
        val s = store()
        val tiles = if (p.held.inTrunkFile) (s.tile(p.held, key.z, key.x, key.y) as? TileAnswer.Here)?.let { mapOf(0 to it.tile) } else s.content(p.held)?.tiles
        val levels = BlockTiles.whole(key, p.item.depth)
        val go = tiles?.filter { (i, t) -> t.counts && levels.has(i) }?.mapValues { (_, t) -> t.bytes?.let { sourceTile(key.layer, it, t.schema) } ?: BlockTile.NONE } ?: return null
        val meta = BlockMeta.of("phone", BlockVersion(null, p.item.source.dataMs), BlockOrigin.PEER, null, p.item.source.credits)
        val c = BlockContent(key, meta, p.held.fetchedAtMs, go, p.item.rank.takeIf { key.layer != BlockLayer.MAP })
        if (c.depth.let { it == null || it < p.item.depth }) return null
        BlockFile.encode(c).also { encoded[p.item.tag] = it }
    }
}

/**
 * T586: under which names the blocks of one other phone lie here. A block of this phone's own source keeps that source's name, whatever its version, so
 * that a later update from the source replaces it; any other lies under `phone-<tag>`, as this phone cannot fetch it again. [device] is the other
 * phone's word and becomes a hash; no text of its own becomes a name. Under which of them a block lies matters to no reader ([Areas.copiesOf]).
 */
internal class PeerNames(device: String, private val ownKey: String?) {
    val phoneKey: String = PeerBlocks.PHONE + PeerBlocks.hash("dystopo phone\n$device", 4)

    fun metaOf(s: PeerListing.Source, owner: String, clock: BlockClock): BlockMeta {
        val version = s.version?.let { BlockVersion(it, PackPrecedence.versionMs(it)) } ?: BlockVersion()
        // A version of a day to come is none that the source ever announced.
        if (isOf(ownKey, s) && listOfNotNull(version.dataMs, s.dataMs).none(clock::isAhead)) return BlockMeta.of("$ownKey/${s.layer.route}", version, BlockOrigin.PEER, owner, s.credits)
        return BlockMeta.of("$phoneKey/${s.layer.route}", BlockVersion(null, s.dataMs?.takeUnless(clock::isAhead)), BlockOrigin.PEER, owner, s.credits)
    }

    companion object {
        fun isOf(key: String?, s: PeerListing.Source) = key != null && PeerBlocks.sourceHash("$key/${s.layer.route}") == s.hash

        /** The version of this phone's source [key] that most blocks of [l] have, for a new area's record. */
        fun mostly(key: String?, l: PeerListing, clock: BlockClock): Map<BlockLayer, String> = l.items
            .filter { isOf(key, it.source) && it.source.version?.let(PackPrecedence::versionMs)?.let(clock::isAhead) != true }.groupBy { it.key.layer }
            .mapValues { (_, items) -> items.groupingBy { it.source.version.orEmpty() }.eachCount().maxBy { it.value }.key }
    }
}
