package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.ByteWriter

/**
 * T577 (ADR 0089 item 11): what one routing piece was built from, as text: the piece of map block ([px], [py]) at z11 that
 * [PartitionedGraphBuild.partition] makes of the block's own tiles. A piece with the key of the tiles held now is current; one
 * with another key still answers until it is rebuilt. The phone and the server compute it alike, so a server's piece is used
 * when its key is the phone's. It is the piece file's [GraphSource.fingerprint], and holds:
 *
 * - every map tile the piece reads: the block's tiles at the zoom read (z14, or the deepest held), by [TileHash];
 * - every height it reads: the block's z13 tiles ([heightZoom] less where elevation stops shallower);
 * - how the tiles are read (the schema, whether cars are routed) and the builder's version, [GraphTileFile.VERSION]: whatever
 *   changes the bytes built from the same tiles raises that, as it does for every graph file. The key cannot see a changed
 *   builder: **whoever changes its output raises [GraphTileFile.VERSION]**, or old pieces stay current.
 *
 * Equal keys promise equal ways, not equal bytes: the order of a tile's features is not in [TileHash], though the builder's snap
 * (the first vertex of a place stays) and a map's drawing follow it.
 *
 * Not in it: the neighbours (no piece reads them), the dataset's name and the delivery (one content, one piece), the shallower
 * map tiles and the deeper heights (not read), the build time.
 *
 * The key is `p1-` and 32 hex digits, the first 16 bytes of SHA-256 over: `"DYPK"`; bytes 1, [builder], flags (1 OpenMapTiles
 * schema, 2 cars), the map tiles' zoom; [px] and [py] (4 bytes each, least significant first); per map tile, row by row from
 * the north-west, 0 when it is not there, else 1 and its hash (T578a: 2 for a tile of the outdoors schema among OpenMapTiles
 * ones, which only a phone's block has, picked from two copies); the heights' zoom (255 when none is there, and then
 * nothing more); per height tile the same. A change of this layout is another prefix.
 */
object PieceKey {
    /** The hash to give for a tile the source is known to have none of, when [PartitionedGraphBuild.partition] gets its id. */
    val NONE = ByteArray(TileHash.BYTES)

    /**
     * The key. [mapTile] gives a map tile's hash at [z], null exactly when its id is not among those given to
     * [PartitionedGraphBuild.partition] (whether a tile is there decides where the piece's network may go on); [height] a height
     * tile's at [heightZoom], null when it is not held. Above z11 one height tile covers the block.
     */
    fun of(
        px: Int, py: Int, z: Int, mapTile: (x: Int, y: Int) -> ByteArray?, heightZoom: Int, height: (x: Int, y: Int) -> ByteArray?,
        openMapTiles: Boolean = true, drive: Boolean = true, builder: Int = GraphTileFile.VERSION,
        outdoors: (x: Int, y: Int) -> Boolean = { _, _ -> false },
    ): String {
        require(z in ZOOM..RoutingGraphBuilder.MAX_ZOOM) { "map tiles at z$z" }
        require(heightZoom in 0..MAX_HEIGHT_ZOOM) { "heights at z$heightZoom" }
        val w = ByteWriter(16 + 80 * (TileHash.BYTES + 1))
        w.bytes("DYPK".encodeToByteArray())
        w.u8(1); w.u8(builder); w.u8((if (openMapTiles) 1 else 0) or (if (drive) 2 else 0)); w.u8(z)
        w.i32(px); w.i32(py)
        fun put(h: ByteArray?, mark: Int = 1) {
            if (h == null) { w.u8(0); return }
            require(h.size == TileHash.BYTES) { "a tile hash of ${h.size} bytes" }
            w.u8(mark); w.bytes(h)
        }
        for ((x, y) in tiles(px, py, z)) put(mapTile(x, y), if (openMapTiles && outdoors(x, y)) 2 else 1)
        val heights = tiles(px, py, heightZoom).map { (x, y) -> height(x, y) }
        val any = heights.any { it != null }
        w.u8(if (any) heightZoom else 255)
        if (any) for (h in heights) put(h)
        return PREFIX + Sha256.toHex(Sha256().update(w.toByteArray()).digest().copyOf(16))
    }

    /** Whether [fingerprint] is a routing piece's key. */
    fun isKey(fingerprint: String): Boolean = fingerprint.startsWith(PREFIX)

    /** The tiles at [z] of block ([px], [py]), row by row; above z11 the one tile over it. */
    fun tiles(px: Int, py: Int, z: Int): List<Pair<Int, Int>> {
        if (z < ZOOM) return listOf((px shr (ZOOM - z)) to (py shr (ZOOM - z)))
        val n = 1 shl (z - ZOOM)
        return (0 until n * n).map { (px * n + it % n) to (py * n + it / n) }
    }

    /**
     * T582: the zoom of the heights a piece of block ([px], [py]) is built from and keyed by, the one rule of phone and server.
     * The deepest there is, z13 or the terrain's own [maxZoom] where that is less; but where a tile of the block is missing there
     * and all are there one zoom up, that zoom, never above z12: a road without a height reads as flat, and the whole block at z12
     * is nearer the truth than a part at z13. [MAX_HEIGHT_ZOOM] when there is no terrain ([maxZoom] null): no height is held
     * then, and the key says so at any zoom.
     */
    fun heightZoom(px: Int, py: Int, maxZoom: Int?, has: (z: Int, x: Int, y: Int) -> Boolean): Int {
        val deepest = minOf(maxZoom ?: return MAX_HEIGHT_ZOOM, MAX_HEIGHT_ZOOM)
        fun whole(z: Int) = tiles(px, py, z).all { (x, y) -> has(z, x, y) }
        return if (deepest - 1 >= MIN_WHOLE_ZOOM && !whole(deepest) && whole(deepest - 1)) deepest - 1 else deepest
    }

    /** The deepest heights a piece reads ([DemElevation]). */
    const val MAX_HEIGHT_ZOOM = 13

    private const val MIN_WHOLE_ZOOM = 12

    /** Also in the mark of a finished pass over a pack's routing pieces (the server's `PieceStore`): a change makes every pack be done again. */
    const val PREFIX = "p1-"
    private const val ZOOM = PartitionedGraphBuild.ZOOM
}
