package io.github.jasondorjeshort.dystopo.app.online

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.SpanList
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.TileAnswer
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.CellBlocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.TileHash

/**
 * T565a (ADR 0089): the one door to a tile the phone holds. Every read of a held map or elevation tile goes through it; what
 * holds the tile is behind it ([LooseTiles], the tile cache; [BothStores], the block store before it). It answers for one *copy*: a source's
 * tiles of one route at one version, named `<source>/<route>[@<version>]` ([OnlineFetcher.Source.prefix], [Areas.keyPrefixes]).
 * Which copies are asked and in what order is the caller's. Never the network. Any thread but the UI's for the reads.
 *
 * Not behind it: tiles made on the phone (contours, shade), writes and deletes, the cache's own budget and counts, and what
 * [DirectSources] looks up of the elevation tiles it rendered.
 */
internal interface HeldReader {
    /** T572a: moves with each tile that moves from one place to another, once the new place has it and before the old one lets go ([settled]). */
    val changes: Long get() = 0L

    /** The tile as stored (gzipped or not): empty where the source's tile is empty, null when the copy does not hold it. */
    fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray?

    fun has(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean

    /** T565b: [has] for each of [tiles] (z, x, y), for a whole block's at once. */
    fun hasEach(copy: String, tiles: List<Triple<Int, Int, Int>>, ext: String): BooleanArray = BooleanArray(tiles.size) { i -> tiles[i].let { (z, x, y) -> has(copy, z, x, y, ext) } }

    /** The stored bytes, without reading them; null when the copy does not hold the tile. */
    fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long?

    /**
     * T572a: what tells a tile's bytes from others under the same name, without reading them: a block's checksum of it (`c<crc>`), or a
     * loose tile's size; null when the copy does not hold it. Of the tile [read] answers: once a damaged one was met, of the next.
     */
    fun stamp(copy: String, z: Int, x: Int, y: Int, ext: String): String? = size(copy, z, x, y, ext)?.toString()

    /**
     * T593: whether a tile it says it [has] is there: the cache's index can name one whose file a removal deleted as it was stored
     * again. A look at the disk a tile, so for a download that would skip it, not for a picture.
     */
    fun onDisk(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = has(copy, z, x, y, ext)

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

/** How often a reader looks again. */
internal const val LOOKS_AGAIN = 2

/**
 * T572a: what [look] finds. A tile moves by being written in its new place and then deleted in the old one, so a reader that asks
 * the new place first and the old one second can miss it in both; so it can under two names, when an update writes the new
 * version's block and frees the older one's. Where [look] finds nothing and [changes] has moved since it began, it looks again, at
 * most twice; then nothing is there. A miss with nothing moving costs one read of a counter. Around the whole walk where several
 * names are asked, not around each.
 */
internal inline fun <T : Any> settled(changes: () -> Long, look: () -> T?): T? {
    var n = 0
    while (true) {
        val was = changes()
        look()?.let { return it }
        if (n++ == LOOKS_AGAIN || changes() == was) return null
    }
}

internal inline fun <T : Any> HeldReader.settled(look: () -> T?): T? = settled({ changes }, look)

/** [settled] for a yes or no: no only where nothing moved. */
internal inline fun HeldReader.settledYes(look: () -> Boolean): Boolean = settled { if (look()) true else null } == true

/** As [settled], for an answer over many tiles that is never nothing: the one during which nothing moved, or the last. */
internal inline fun <T> HeldReader.steady(look: () -> T): T {
    repeat(LOOKS_AGAIN) {
        val was = changes
        val t = look()
        if (changes == was) return t
    }
    return look()
}

/** T572a: by the whole key, `<source>/<route>[@<version>]/<path>`, for who made it as one text ([DirectSources]). */
internal fun HeldReader.readKey(key: String): ByteArray? = split(key).let { (copy, path) -> read(copy, path) }
internal fun HeldReader.hasKey(key: String): Boolean = split(key).let { (copy, path) -> has(copy, path) }
private fun split(key: String): Pair<String, String> = key.indexOf('/', key.indexOf('/') + 1).let { key.substring(0, it) to key.substring(it + 1) }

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
    override fun onDisk(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = cache.fileIsThere("$copy/$z/$x/$y.$ext")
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

/**
 * T572a (ADR 0089): the tiles held in both stores while an upgraded phone has some of each: the saved blocks of [blocks], the last
 * fetched first, then the staged ones, then the [loose] tiles. A copy half in each is one copy to whoever asks, by the tile.
 *
 * A tile the source has none of is held ([has], [mask]) and has no bytes ([read], [size]): nothing asks the network for it to
 * complete an area, and a view online may ask again. What is no map or elevation tile's path is the loose store's alone.
 *
 * A tile that moves while it is looked for is found ([settled]). [mask], [spans] and [forEachKey] ask the loose tiles first and then
 * one listing of the files, the way a tile moves, and need no second look within one copy.
 */
internal class BothStores(private val blocks: BlockStore, val loose: HeldReader) : HeldReader {
    override val changes: Long get() = blocks.changes

    /**
     * What a download has in memory of a block it is filling ([io.github.jasondorjeshort.dystopo.app.blocks.BlockGather]): read first,
     * so a view of the same ground asks nothing twice. Only [read]: such a tile is not held, a restart does not find it.
     */
    @Volatile var open: ((copy: String, key: BlockKey, index: Int) -> BlockTile?)? = null

    /** T612: a read of a tile: which, by which thread, when ([System.nanoTime]), how long, and whether it gave bytes. */
    class Read(val tile: String, val thread: String, val from: Long, val ns: Long, val found: Boolean)

    /** T612: the first read that ended in this process, and the first that gave bytes: what a cold start's first tile waited. */
    @Volatile var firstRead: Read? = null
        private set
    @Volatile var firstTile: Read? = null
        private set

    private inline fun noted(tile: () -> String, read: () -> ByteArray?): ByteArray? {
        if (firstTile != null) return read()
        val from = System.nanoTime()
        val b = read()
        val r = Read(tile(), Thread.currentThread().name, from, System.nanoTime() - from, b != null)
        synchronized(this) {
            if (firstRead == null) firstRead = r
            if (r.found && firstTile == null) firstTile = r
        }
        return b
    }

    private fun inMemory(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? {
        val o = open ?: return null
        val key = BlockKey.of(layerOf(copy, ext) ?: return null, z, x, y) ?: return null
        return o(copy, key, BlockTiles.index(key, z, x, y))?.bytes
    }

    private fun layerOf(copy: String, ext: String): BlockLayer? {
        if ('/' !in copy) return BlockLayer.entries.firstOrNull { it.ext == ext } // an opened file's, named by its hash
        val route = copy.substring(copy.indexOf('/') + 1).substringBefore('@')
        return BlockLayer.entries.firstOrNull { it.route == route && it.ext == ext }
    }

    /** The files of [copy] that hold the tile, in the order they are asked; none where the store holds nothing. */
    private fun files(copy: String, z: Int, x: Int, y: Int, ext: String): List<BlockStore.Held> {
        if (blocks.isEmpty) return emptyList()
        val key = BlockKey.of(layerOf(copy, ext) ?: return emptyList(), z, x, y) ?: return emptyList()
        val files = files(copy, key)
        if (files.isEmpty()) return files
        val i = BlockTiles.index(key, z, x, y)
        return files.filter { blocks.tilesOf(it).has(i) }
    }

    /**
     * The files of [copy] in block [key], the last fetched first and the staged ones last. Of [any]: every saved copy, an opened file's trunk
     * tiles too. T586: the loop, the plan and the rows count each saved copy of a block as held, whoever brought it and under whatever name; so an
     * area reads by [any] after its own names, and nothing counts for it that it cannot read.
     */
    fun files(copy: String, key: BlockKey): List<BlockStore.Held> = when {
        copy.startsWith(ANY) -> blocks.copies(key).sortedByDescending { it.copy.fetchedAtMs }
        '/' !in copy -> blocks.copies(key).filter { it.copyName == copy }
        else -> blocks.files(key).filter { it.copyName == copy }
    }

    /** The tiles of [copy] the block store holds of [key]. */
    fun inBlocks(copy: String, key: BlockKey): BlockTiles = files(copy, key).fold(BlockTiles()) { a, h -> a + blocks.tilesOf(h) }

    /** T576: whether a saved block of [copy] has the tile with its bytes: not one still staged, nor one that says the source has none. */
    fun isSaved(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = files(copy, z, x, y, ext).any { !it.staged && blocks.info(it, z, x, y)?.bytes != null }

    /** The tile as a block holds it, from either store; one the source has none of too. */
    fun tile(copy: String, z: Int, x: Int, y: Int, ext: String): BlockTile? {
        val layer = layerOf(copy, ext) ?: return null
        return settled {
            files(copy, z, x, y, ext).firstNotNullOfOrNull { (blocks.tile(it, z, x, y) as? TileAnswer.Here)?.tile }
                ?: loose.read(copy, z, x, y, ext)?.let { sourceTile(layer, it, loose.schema(copy, z, x, y, ext) ?: MapSchema.UNKNOWN) }
        }
    }

    override fun read(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = noted({ "$copy/$z/$x/$y.$ext" }) { readNow(copy, z, x, y, ext) }

    private fun readNow(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? =
        settled { inMemory(copy, z, x, y, ext) ?: files(copy, z, x, y, ext).firstNotNullOfOrNull { (blocks.tile(it, z, x, y) as? TileAnswer.Here)?.tile?.bytes } ?: loose.read(copy, z, x, y, ext) }

    override fun has(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = settledYes { files(copy, z, x, y, ext).isNotEmpty() || loose.has(copy, z, x, y, ext) }

    override fun hasEach(copy: String, tiles: List<Triple<Int, Int, Int>>, ext: String): BooleanArray {
        val layer = layerOf(copy, ext) ?: return loose.hasEach(copy, tiles, ext)
        val out = BooleanArray(tiles.size)
        settledYes {
            if (!blocks.isEmpty) {
                val seen = HashMap<BlockKey, BlockTiles>()
                for (i in tiles.indices) if (!out[i]) {
                    val (z, x, y) = tiles[i]
                    out[i] = BlockKey.of(layer, z, x, y)?.let { k -> seen.getOrPut(k) { inBlocks(copy, k) }.has(BlockTiles.index(k, z, x, y)) } == true
                }
            }
            val rest = tiles.indices.filter { !out[it] }
            if (rest.isNotEmpty()) loose.hasEach(copy, rest.map { tiles[it] }, ext).forEachIndexed { n, has -> if (has) out[rest[n]] = true }
            out.all { it }
        }
        return out
    }

    override fun size(copy: String, z: Int, x: Int, y: Int, ext: String): Long? =
        settled { files(copy, z, x, y, ext).firstNotNullOfOrNull { blocks.info(it, z, x, y)?.bytes } ?: loose.size(copy, z, x, y, ext) }

    override fun stamp(copy: String, z: Int, x: Int, y: Int, ext: String): String? =
        settled { files(copy, z, x, y, ext).firstNotNullOfOrNull { f -> crcOf(f, z, x, y)?.let { "c%08x".format(it) } } ?: loose.stamp(copy, z, x, y, ext) }

    /** The checksum of tile z/x/y of [f], one of [files]; null where it is a note, or cannot be read. */
    private fun crcOf(f: BlockStore.Held, z: Int, x: Int, y: Int): Long? {
        fun told() = blocks.info(f, z, x, y)?.takeIf { it.bytes != null }?.crc
        if (f.layer != BlockLayer.ELEVATION || f.inTrunkFile) return told()
        val i = BlockTiles.index(f.key, z, x, y)
        synchronized(crcs) { crcs[f.write] }?.let { a -> return a[i].takeIf { it >= 0 } }
        var tiles = 0
        BlockTiles.forEach(f.key, f.key.holds) { _, _, _ -> tiles++ }
        val all = LongArray(tiles) { NOTE }
        val has = blocks.tilesOf(f)
        var sure = true // a disk that failed once is asked again
        BlockTiles.forEach(f.key, f.key.holds) { a, b, c -> BlockTiles.index(f.key, a, b, c).let { n -> if (has.has(n)) blocks.info(f, a, b, c).let { t -> if (t == null) sure = false else if (t.bytes != null) all[n] = t.crc } } }
        if (!sure) return told()
        synchronized(crcs) { crcs[f.write] = all }
        return all[i].takeIf { it >= 0 }
    }

    /**
     * T638: the checksums of the elevation blocks asked about lately, a file's all at once: a look at the ground under a tile asks some tens, in a
     * kept trip's file with the notes and in the file that has the tile, and the store keeps few files open. A file never changes; a new one is another key.
     */
    private val crcs = object : LinkedHashMap<BlockStore.Write, LongArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BlockStore.Write, LongArray>?) = size > CRC_FILES
    }

    override fun onDisk(copy: String, z: Int, x: Int, y: Int, ext: String): Boolean = settledYes { files(copy, z, x, y, ext).isNotEmpty() || loose.onDisk(copy, z, x, y, ext) }

    /** [mask] of the tiles that are there ([onDisk]): the ones a download need not ask for. */
    fun maskOnDisk(copy: String, ext: String, key: CellKey): Long {
        var m = mask(copy, ext, key)
        Cells.forEachTile(key, m) { x, y -> if (!onDisk(copy, key.z, x, y, ext)) m = m and Cells.bit(key, x, y).inv() }
        return m
    }

    override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String): MapSchema? {
        if (layerOf(copy, ext) == BlockLayer.MAP) settled { // a loose tile without a mark is told like none
            files(copy, z, x, y, ext).firstNotNullOfOrNull { blocks.info(it, z, x, y)?.takeIf { t -> t.bytes != null } }?.schema ?: loose.schema(copy, z, x, y, ext)?.takeIf { it != MapSchema.UNKNOWN }
        }?.let { return it }
        return loose.schema(copy, z, x, y, ext)
    }

    override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? {
        return settled {
            files(copy, z, x, y, ext).firstNotNullOfOrNull { f ->
                blocks.info(f, z, x, y)?.hash ?: (blocks.tile(f, z, x, y) as? TileAnswer.Here)?.tile?.bytes?.let { TileHash.of(f.layer, it) }
            } ?: loose.hash(copy, z, x, y, ext)
        }
    }

    override fun mask(copy: String, ext: String, key: CellKey): Long {
        var m = loose.mask(copy, ext, key)
        if (blocks.isEmpty || layerOf(copy, ext) == null) return m
        for (b in CellBlocks.blocksOf(key)) inBlocks(copy, b).takeIf { it.count > 0 }?.let { t -> CellBlocks.cellsOf(b, key.source, t).firstOrNull { it.key == key }?.let { m = m or it.mask } }
        return m
    }

    override fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) = spans(copy, ext, z, y, x0, x1, out, null)

    /** [seen], T618: of a walk over many rows, the tiles of [copy] in each block that it has met. */
    fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList, seen: MutableMap<BlockKey, BlockTiles>?) {
        loose.spans(copy, ext, z, y, x0, x1, out)
        val layer = if (blocks.isEmpty) null else layerOf(copy, ext)
        var x = x0
        while (layer != null && x <= x1) {
            val key = BlockKey.of(layer, z, x, y) ?: return
            val end = if (key.isTrunk) x else minOf(x1, ((key.x + 1) shl (z - key.z)) - 1)
            val t = seen?.getOrPut(key) { inBlocks(copy, key) } ?: inBlocks(copy, key)
            if (t.count > 0) for (i in x..end) if (t.has(BlockTiles.index(key, z, i, y))) out.add(i, i)
            x = end + 1
        }
    }

    /** A key both stores hold comes once. */
    override fun forEachKey(copies: List<String>, f: (String) -> Unit) {
        val told = HashSet<String>()
        loose.forEachKey(copies) { if (told.add(it)) f(it) }
        forEachBlockKey({ copy -> copies.any { "$copy/".startsWith(it) } }) { if (told.add(it)) f(it) }
    }

    /** The keys of the store's tiles as the loose ones are named, those of the copies [of] takes; one in two files comes twice. */
    fun forEachBlockKey(of: (String) -> Boolean = { true }, f: (String) -> Unit) {
        for (h in blocks.all()) if (!h.isTrunkFile && of(h.copyName)) blocks.tilesOf(h).let { t -> keys(h.copyName, h.key, t, f) }
    }

    private fun keys(copy: String, key: BlockKey, tiles: BlockTiles, f: (String) -> Unit) {
        if (tiles.count > 0) BlockTiles.forEach(key, key.holds) { z, x, y -> if (tiles.has(BlockTiles.index(key, z, x, y))) f("$copy/$z/$x/$y.${key.layer.ext}") }
    }

    // Where the store was empty the loose tiles are asked as text; the first block may come meanwhile, so on a miss it is asked again.
    override fun read(copy: String, path: String): ByteArray? = noted({ "$copy/$path" }) { readNow(copy, path) }

    private fun readNow(copy: String, path: String): ByteArray? {
        tileOf(copy, path)?.let { (z, x, y) -> return readNow(copy, z, x, y, path.substringAfterLast('.')) }
        return loose.read(copy, path) ?: tileOf(copy, path)?.let { (z, x, y) -> readNow(copy, z, x, y, path.substringAfterLast('.')) }
    }

    override fun has(copy: String, path: String): Boolean {
        tileOf(copy, path)?.let { (z, x, y) -> return has(copy, z, x, y, path.substringAfterLast('.')) }
        return loose.has(copy, path) || tileOf(copy, path)?.let { (z, x, y) -> has(copy, z, x, y, path.substringAfterLast('.')) } == true
    }

    override fun schema(copy: String, path: String): MapSchema? {
        fun numbers() = tileOf(copy, path)?.let { (z, x, y) -> schema(copy, z, x, y, path.substringAfterLast('.')) }
        return numbers() ?: loose.schema(copy, path)?.takeIf { it != MapSchema.UNKNOWN } ?: numbers() ?: loose.schema(copy, path)
    }

    /** The tile a [path] names, where a block may hold it. */
    private fun tileOf(copy: String, path: String): Triple<Int, Int, Int>? =
        if (open == null && blocks.isEmpty || layerOf(copy, path.substringAfterLast('.')) == null) null else OnlineFetcher.tileOfPath(path)

    companion object {
        private const val ANY = "+any/"

        /** No checksum: the source has no tile there. */
        private const val NOTE = -1L

        /** Files whose checksums are kept, some 200 bytes each: the blocks of a few views and of the trips over them. */
        private const val CRC_FILES = 1024

        /** T586: the name under which every saved block of [route] is read ([files]). No source is called so ([OnlineFetcher.keyFor]), and no tile lies loose under it. */
        fun any(route: String): String = ANY + route

        fun isAny(copy: String): Boolean = copy.startsWith(ANY)
    }

    // ---- Who must hear of a change ----

    /** Whether a block holds the loose tile [key]: when it leaves the loose store, it has moved and is not lost. */
    fun inBlock(key: String): Boolean {
        val cut = key.indexOf('/', key.indexOf('/') + 1)
        if (cut < 0) return false
        val copy = key.substring(0, cut)
        val (z, x, y) = tileOf(copy, key.substring(cut + 1)) ?: return false
        return files(copy, z, x, y, key.substringAfterLast('.')).isNotEmpty()
    }

    /** [hook] of the tile cache's index ([TileCache.onIndex]), not told of a tile that went from there because a block holds it. */
    fun unlessMoved(hook: (String, Boolean) -> Unit): (String, Boolean) -> Unit = { key, present -> if (present || !inBlock(key)) hook(key, present) }

    /**
     * Tells [ledger], as the tile cache's index tells it, of each tile that came to be held in a block, or that no store holds any
     * more: a block that went takes the records of its cells. Then [picks] of the block, and whether a tile of it went or is another now.
     */
    fun follow(ledger: (String, Boolean) -> Unit, picks: (BlockKey, Boolean) -> Unit) {
        blocks.onChange = { c ->
            var lost = false
            keys(c.copy, c.key, c.came) { ledger(it, true) }
            keys(c.copy, c.key, c.gone) { if (!has(c.copy, it.substring(c.copy.length + 1))) { lost = true; ledger(it, false) } }
            picks(c.key, lost || c.rewritten)
        }
    }
}
