package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.SpanList
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileHash

/**
 * T565a (ADR 0089): the one door to a tile the phone holds. Every read of a held map or elevation tile goes through it; what
 * holds the tile is behind it ([LooseTiles], the tile cache; T572a adds the block store). It answers for one *copy*: a source's
 * tiles of one route at one version, named `<source>/<route>[@<version>]` ([OnlineFetcher.Source.prefix], [Areas.keyPrefixes]).
 * Which copies are asked and in what order is the caller's. Never the network. Any thread but the UI's for the reads.
 *
 * Not behind it: tiles made on the phone (contours, shade), writes and deletes, the cache's own budget and counts, and what
 * [DirectSources] looks up of the elevation tiles it rendered.
 */
internal interface HeldReader {
    /** The tile as stored (gzipped or not): empty where the source's tile is empty, null when the copy does not hold it. */
    fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray?

    fun has(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean

    /** T565b: [has] for each of [tiles] (z, x, y), for a whole block's at once. */
    fun hasEach(copy: String, tiles: List<Triple<Int, Int, Int>>, ext: String): BooleanArray = BooleanArray(tiles.size) { i -> tiles[i].let { (z, x, y) -> has(copy, z, x, y, ext) } }

    /** The stored bytes, without reading them; null when the copy does not hold the tile. */
    fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long?

    /** The schema of a map tile the copy holds; null for a tile of another route. */
    fun schema(copy: String, z: Int, x: Int, y: Int, ext: String): MapSchema?

    /** The content hash ([TileHash]) of a map or elevation tile; null when the copy does not hold it. It may cost a read and a decode. */
    fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray?

    /** The tiles the copy holds of the square [key], as its mask ([io.github.jasondorjeshort.dystopo.areas.Cells.bit]). */
    fun mask(copy: String, ext: String, key: CellKey): Long

    /** Adds to [out] the spans of x the copy holds on row [y] of zoom [z], clipped to [x0]..[x1]: a box is its rows. */
    fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList)

    /**
     * Every key `<copy>/<z>/<x>/<y>.<ext>` held of [copies]. A key of a copy whose name only begins like one of them may come too.
     * [f] may run under the store's lock: it only collects.
     */
    fun forEachKey(copies: List<String>, f: (String) -> Unit)

    // The same by path, `z/x/y.ext`, for who has it as text. A path that is no tile's (a glyph range) is held by the cache alone.
    fun read(copy: String, path: String): ByteArray? = OnlineFetcher.tileOfPath(path)?.let { (z, x, y) -> read(copy, z, x, y, extOf(path)) }
    fun has(copy: String, path: String): Boolean = OnlineFetcher.tileOfPath(path)?.let { (z, x, y) -> has(copy, z, x, y, extOf(path)) } == true
    fun schema(copy: String, path: String): MapSchema? = OnlineFetcher.tileOfPath(path)?.let { (z, x, y) -> schema(copy, z, x, y, extOf(path)) }

    private fun extOf(path: String) = path.substringAfterLast('.')
}

/** The loose tiles of [cache], a file each under `<copy>/<path>`. [schemas] knows their schemas, [rows] is the cache's index as rows. */
internal class LooseTiles(
    private val cache: TileCache,
    private val rows: () -> CachedRows = { Areas.rowsOf(cache) },
    private val schemas: () -> SchemaMarks,
) : HeldReader {
    override fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = cache.get("$copy/$z/$x/$y.$ext")
    override fun has(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = cache.contains("$copy/$z/$x/$y.$ext")
    override fun hasEach(copy: String, tiles: List<Triple<Int, Int, Int>>, ext: String): BooleanArray = cache.containsEach(copy, tiles.map { (z, x, y) -> "$z/$x/$y.$ext" })
    override fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long? = cache.sizeOf("$copy/$z/$x/$y.$ext")
    override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String): MapSchema? = schemas().schemaOf("$copy/$z/$x/$y.$ext")

    override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? {
        val route = copy.substringAfter('/').substringBefore('@')
        val layer = BlockLayer.entries.firstOrNull { it.route == route } ?: return null
        return read(copy, z, x, y, ext)?.let { TileHash.of(layer, it) }
    }

    override fun mask(copy: String, ext: String, key: CellKey): Long =
        rows().mask(copy, ext, key.z, key.cx shl key.shift, key.cy shl key.shift, key.side)

    override fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) = rows().spans(copy, ext, z, y, x0, x1, out)

    override fun forEachKey(copies: List<String>, f: (String) -> Unit) = cache.forEachKey { k -> if (copies.any { k.startsWith(it) }) f(k) }

    // By path the key is made at once, with no numbers read out of it: the map asks so many times a second.
    override fun read(copy: String, path: String): ByteArray? = cache.get("$copy/$path")
    override fun has(copy: String, path: String): Boolean = cache.contains("$copy/$path")
    override fun schema(copy: String, path: String): MapSchema? = schemas().schemaOf("$copy/$path")
}
