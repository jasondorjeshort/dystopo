package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.HashBy
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson

/**
 * T583b (ADR 0089 item 10): what a block's own tiles come from, as the server's `/blocks` names it. [version] is for equality only and null
 * while the server cannot tell; [dataMs] the data's date, null where none is known. Neither is ever compared with a route-wide version.
 *
 * A block keeps the one it was fetched under in its dataset record ([record], `docs/reference/block-format.md`): in the very file that has
 * the tiles, so the two cannot come apart, and carried unread by an app that does not know it.
 */
internal data class BlockGroup(val version: String?, val dataMs: Long?) {
    /** For [BlockMeta.record]; nothing where the server could not name it, so that the block counts as one from before this. */
    fun record(): Map<String, Any?> = if (version == null) emptyMap() else mapOf(KEY to listOfNotNull("version" to version, dataMs?.let { "dataMs" to it }).toMap())

    /** Whether this is older data than [stored]; without both dates it is not. */
    fun isOlderThan(stored: BlockGroup?): Boolean = dataMs != null && stored?.dataMs != null && dataMs < stored.dataMs

    companion object {
        const val KEY = "group"

        /** The one that [meta] keeps; null: stored before this, or by an ask the server did not answer. */
        fun of(meta: BlockMeta): BlockGroup? = (meta.record[KEY] as? Map<*, *>)?.let { m -> (m["version"] as? String)?.let { BlockGroup(it, (m["dataMs"] as? Number)?.toLong()) } }
    }
}

/** T583b: what the server's listing says of the blocks asked for; [retryAfterMs]: when to ask for the pending ones again. */
internal class BlockListing(val blocks: Map<BlockKey, Of>, val retryAfterMs: Long = DEFAULT_RETRY_MS) {
    /** One block: its [hash]; or [pending], still being worked out there; or neither, unknown. */
    class Of(val group: BlockGroup, val hash: ByteArray? = null, val pending: Boolean = false)

    companion object {
        /** The most blocks of one ask. */
        const val MOST = 4_096
        const val DEFAULT_RETRY_MS = 5_000L

        /** No server's word makes a pass wait longer at a time. */
        const val MOST_RETRY_MS = 15_000L

        /** The body of an ask. */
        fun ask(layer: BlockLayer, depth: Int, keys: List<BlockKey>): ByteArray =
            MiniJson.encode(linkedMapOf("layer" to layer.route, "depth" to depth, "blocks" to keys.map(::name))).encodeToByteArray()

        fun name(k: BlockKey) = "${k.z}/${k.x}/${k.y}"

        /** The depth to ask for [k] with, held to [depth]: a shallower tile is a block of one whatever the depth, and its own zoom is none that a server takes. */
        fun depth(k: BlockKey, depth: Int) = if (k.isTrunk) k.layer.deepest else depth

        /**
         * The answer [body] to an ask for [keys]; null where it is not that: no JSON, of another layer or depth, or with a hash of another
         * definition ([TileHash.VERSION]). A block in no place, or under a key this app does not know, is unknown.
         */
        fun read(layer: BlockLayer, depth: Int, keys: List<BlockKey>, body: ByteArray): BlockListing? = reading {
            val m = MiniJson.parseObject(body.decodeToString())
            require(m["layer"] == layer.route && (m["depth"] as Number).toInt() == depth)
            val asked = keys.associateBy(::name)
            val out = HashMap<BlockKey, Of>()
            for (g in m["groups"] as List<*>) {
                g as Map<*, *>
                val group = groupOf(g)
                for ((name, hash) in (g["hashes"] as Map<*, *>?).orEmpty()) asked[name.toString()]?.let { out[it] = Of(group, hashOf(hash as String)) }
                for ((key, names) in g) if (key != "hashes" && names is List<*>) for (n in names) asked[n.toString()]?.let { out[it] = Of(group, pending = key == "pending") }
            }
            for (k in keys) if (k !in out) out[k] = Of(BlockGroup(null, null))
            BlockListing(out, (m["retryAfterS"] as Number?)?.let { (it.toDouble() * 1_000).toLong().coerceIn(1_000L, MOST_RETRY_MS) } ?: DEFAULT_RETRY_MS)
        }
    }
}

/** T583b: one block's tiles as the server has them, by their index: the hash of each it [tiles] knows, and those it knows there are [none] of. The rest is unknown. */
internal class TileListing(val group: BlockGroup, val tiles: Map<Int, ByteArray>, val none: BlockTiles) {
    companion object {
        /** The answer [body] to an ask for [key] to [depth]; null where it is not that, as [BlockListing.read] has it. */
        fun read(key: BlockKey, depth: Int, body: ByteArray): TileListing? = reading {
            val m = MiniJson.parseObject(body.decodeToString())
            require(m["layer"] == key.layer.route && m["block"] == BlockListing.name(key))
            val index = HashMap<String, Int>()
            BlockTiles.forEach(key, minOf(depth, key.deepest)) { z, x, y -> index["$z/$x/$y"] = BlockTiles.index(key, z, x, y) }
            val tiles = HashMap<Int, ByteArray>()
            for ((name, hash) in m["tiles"] as Map<*, *>) index[name.toString()]?.let { tiles[it] = hashOf(hash as String) }
            var none = BlockTiles()
            for (name in (m["none"] as List<*>?).orEmpty()) index[name.toString()]?.let { none = none.plus(it) }
            // Said twice, and not the same: known by neither.
            for (name in (m["unknown"] as List<*>?).orEmpty()) index[name.toString()]?.let { tiles -= it; none -= BlockTiles().plus(it) }
            for (i in tiles.keys.filter(none::has)) { tiles -= i; none -= BlockTiles().plus(i) }
            TileListing(groupOf(m), tiles, none)
        }
    }
}

private const val MOST_NAME = 256

private fun groupOf(m: Map<*, *>) = BlockGroup((m["version"] as String?)?.also { require(it.isNotEmpty() && it.length <= MOST_NAME) }, (m["dataMs"] as Number?)?.toLong())

/** The hash that [hex] writes; thrown out of it: it is none, or not one this app could compare. */
private fun hashOf(hex: String): ByteArray {
    require(hex.length == 2 * TileHash.BYTES && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
    return ByteArray(TileHash.BYTES) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }.also { require(it[0] == TileHash.VERSION.toByte()) }
}

/** What a server may send is not to be trusted to be what it says: whatever goes wrong with it is no answer. */
private inline fun <T : Any> reading(read: () -> T): T? = try { read() } catch (_: RuntimeException) { null }

/**
 * T583b: the content of [this] by the phone's own reckoning: each tile with its hash, those that the source has none of (or gives as nothing) without.
 * One kept in the file counts where the phone made it by the definition of today. Null where the block says too little for a comparison.
 */
internal fun BlockContent.hashed(depth: Int): Map<Int, BlockTile>? {
    val all = BlockTiles.whole(key, depth)
    if ((all - held).count != 0) return null
    return try { tiles.filterKeys(all::has).mapValues { (_, t) -> t.hashed(key.layer) } } catch (_: RuntimeException) { null }
}

/** The hash of the block whose tiles these are ([hashed]), as the server makes it. */
internal fun blockHash(tiles: Map<Int, BlockTile>): ByteArray = TileHash.block(tiles.keys.sorted().map { tiles.getValue(it).hash })

/** This tile with the phone's own hash of it. */
internal fun BlockTile.hashed(layer: BlockLayer): BlockTile {
    val b = bytes
    if (b == null || b.isEmpty()) return if (hash == null) this else BlockTile(b, schema, clipped, type, compression)
    if (hashBy == HashBy.PHONE && hash!![0] == TileHash.VERSION.toByte()) return this
    return BlockTile(b, schema, clipped, type, compression, TileHash.of(layer, b), HashBy.PHONE)
}

/**
 * T583b: what a refresh does with a block that is older than the source by the route-wide version, from what `/blocks` says of it ([compare]).
 */
internal enum class Refresh {
    /** All of it is fetched, as from a server without a listing. */
    WHOLE,

    /** It stays as it is, and is asked for again at the next refresh. */
    KEEP,

    /** The server's tiles are these very ones: it is written again under the source's version, and nothing is fetched. */
    SAME,

    /** The server does not hold all its tiles now, but what they come from has not changed: as [SAME], and it keeps its date. */
    UNCHANGED,

    /** The block's tiles are asked for, and those that are unknown or differ are fetched. */
    TILES;

    companion object {
        /**
         * For a block stored under [stored] whose hash [own] gives, null where it cannot; [old]: past the age that its layer has where no source gives a
         * date (ADR 0060). No answer makes a block older than it is: what is of an older date than the block's is kept from.
         */
        fun compare(listed: BlockListing.Of, stored: BlockGroup?, old: Boolean, own: () -> ByteArray?): Refresh {
            val group = listed.group
            if (listed.pending) return KEEP
            if (listed.hash != null) return when (TileHash.same(listed.hash, own() ?: return WHOLE)) {
                null -> WHOLE
                true -> SAME
                false -> if (group.isOlderThan(stored)) KEEP else TILES
            }
            return when {
                group.version == null -> KEEP
                group.version == stored?.version -> if (old) WHOLE else UNCHANGED
                group.isOlderThan(stored) -> KEEP
                else -> TILES
            }
        }
    }
}
