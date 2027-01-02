package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.dem.DepthBlend
import io.github.jasondorjeshort.dystopo.dem.EdgeBlend
import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.TileId
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ElevationImageDecoder
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * T568 (ADR 0089 item 5): the elevation a contour, shade or cliff tile is made from, as the one door ([HeldTiles.find]) has it
 * now: which copy gives each tile of the windows it reads, nothing read. Zoom by zoom up from the one read, until a zoom has
 * every tile whole: there the reading ends ([DepthBlend]). Each window counts [DepthBlend]'s band around it too.
 *
 * [name] is what the made tile is stored under: each elevation tile with its copy and stored size, `-` where the phone has none. It
 * moves when one of them comes, goes, changes its copy or its bytes, and at nothing else: no date, no count of changes and no
 * block's id is in it (`HeldBlock.id` moves with a fetch that brought nothing new, and not with every rewrite). So it is the same
 * after a restart, and in whatever block the same tiles lie. A loose tile that moves into a block is named anew once, by its checksum
 * there and no more by its size: what was made from it is made once more. What a tile's copy and bytes are named by, and what that
 * relies on: [ElevationLooks.storedName]. A contour tile's look holds what the tile is to be sampled with too
 * ([options]), so that it is made at the zooms that were looked at: at any other there is nothing to find, and the tile is blank.
 *
 * T638: an area's note that its source has no tile ([HeldTile.noted], what [HeldTiles.find] gives where no copy has one) is held, so never
 * [lacking] and never asked for, but it has no cells: the look goes on to the wider zooms under it, and the made tile is drawn from those.
 */
class PickedElevation private constructor(private val tiles: LinkedHashMap<TileId, HeldTile?>, private val top: Set<TileId>, private val core: Set<TileId>, private val named: Map<TileId, String>, private val cuts: Map<TileId, PackBounds>, private val full: Set<TileId>, /** [HeldPicks.generation] as it was looked at. */ val generation: Long, /** What a contour tile over these is sampled with: the options its windows were planned by; null for any other look. */ val options: ContourTileOptions? = null) {
    /** A square or box of cells of [zoom] from ([x], [y]) on (global pixels); [halo] of them on each side are the neighbours' ground. */
    class Window(val zoom: Int, val x: Int, val y: Int, val width: Int, val height: Int = width, val halo: Int = 0)

    /** The name of these tiles; short enough for a file's. */
    val name: String by lazy {
        val d = MessageDigest.getInstance("SHA-256")
        options?.let { d.update("at ${it.sampleAtDemZoom}\n".toByteArray()) } // the same tiles read at another zoom make other lines
        for (t in tiles.keys) d.update("${t.z}/${t.x}/${t.y}=${named[t] ?: "-"}\n".toByteArray())
        d.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    /** An area holds one of the tiles, or noted that its source has none where a browsed one answers (T638). */
    val areas: Boolean = tiles.values.any { isArea(it) || it?.how == HeldTile.How.BROWSED && it.insteadOf != null }

    /** A map holds one of the tiles. */
    val maps: Boolean = tiles.values.any { it?.ofMap == true }
    val any: Boolean get() = named.isNotEmpty()

    /** The tile under the made one's own ground, at the zoom read, all answer [ok] (null: the phone holds none). */
    fun core(ok: (TileId, HeldTile?) -> Boolean): Boolean = core.all { it !in top || ok(it, tiles[it]) }

    /** A copy holds one of the tiles under the made one's own ground, at any zoom. */
    val under: Boolean get() = core.any { tiles[it] != null }

    /** The tiles at the zoom read that no copy holds whole. */
    val lacking: List<TileId> by lazy { top.filter { it !in full } }

    /** Tile z/x/y is held, or too far from what is read to matter. */
    fun has(z: Int, x: Int, y: Int): Boolean = TileId(z, x, y).let { it !in tiles || tiles[it] != null }

    /** The box past which map tile z/x/y does not count as held; null: none cuts it. */
    fun cut(z: Int, x: Int, y: Int): PackBounds? = cuts[TileId(z, x, y)]
    val hasCuts: Boolean get() = cuts.isNotEmpty()

    /** What the phone holds at z/x/y, among the tiles looked for. */
    fun at(z: Int, x: Int, y: Int): HeldTile? = tiles[TileId(z, x, y)]

    /** The stored name of what [at] gives. */
    fun nameAt(z: Int, x: Int, y: Int): String? = named[TileId(z, x, y)]

    /**
     * What was made from [was] is made from the tiles named here: each tile it had is the same one, and one it lacked is as [read] says it
     * was read (`-`: nobody gave it). One it never read must be missing still, unless it was taken for held then ([asked]).
     */
    fun names(was: PickedElevation, read: Map<TileId, String>, asked: (TileId) -> Boolean): Boolean =
        options?.sampleAtDemZoom == was.options?.sampleAtDemZoom && was.named.all { (t, n) -> t !in tiles || named[t] == n } &&
            tiles.keys.all { t -> t in was.named || read[t]?.let { it == (named[t] ?: "-") } ?: (named[t] == null || t !in was.tiles || asked(t)) }

    /**
     * The copies for [ServedTiles], which looks for a tile drawn from others than are held now. Under the made tile each copy counts;
     * round it only an area's that comes or goes ([ServedTiles.Copy.beside]): a browsed tile that lands there redraws nothing (T602).
     */
    fun copies(copyOf: (HeldTile?) -> ServedTiles.Copy): List<ServedTiles.Copy> =
        tiles.map { (t, h) -> copyOf(h).let { if (t in core) it else it.copy(beside = true) } }

    companion object {
        private const val TILE = 256
        private const val WIDE = 2

        fun isArea(h: HeldTile?): Boolean = h != null && !h.ofMap && (h.how == HeldTile.How.PICK || h.how == HeldTile.How.HOLDER)

        /**
         * What [find] gives for [windows], of which the first is the made tile's own; [low] is the shallowest zoom anything is held at,
         * [stored] names a held tile by its copy and its bytes. A window more than [WIDE] zooms above [low] is of a tile no view asks
         * for: it would read a great many tiles, and nothing is looked up. [box] is where a map's tile is cut (null: it counts whole); [whole]
         * says of a clipped tile that its map holds it whole all the same: no box cuts it, and it is lacking nowhere.
         */
        fun of(windows: List<Window>, low: Int, stored: (HeldTile) -> String, box: (HeldTile) -> PackBounds? = { null }, generation: Long = 0L, whole: (HeldTile) -> Boolean = { false }, options: ContourTileOptions? = null, find: (z: Int, x: Int, y: Int) -> HeldTile?): PickedElevation {
            val tiles = LinkedHashMap<TileId, HeldTile?>()
            val top = HashSet<TileId>()
            val core = HashSet<TileId>()
            val full = HashSet<TileId>()
            for ((i, w) in windows.withIndex()) {
                if (low - w.zoom > WIDE) continue
                val first = w.zoom.coerceIn(low, maxOf(low, HeldTiles.MAX_DEM))
                for (z in first downTo low) {
                    var all = true
                    forTiles(w, z, own = false) { t ->
                        if (t !in tiles) {
                            val h = find(t.z, t.x, t.y)?.takeUnless { it.how == HeldTile.How.OVERVIEW }
                            tiles[t] = h
                            if (h != null && (!h.clipped || whole(h))) full += t
                        }
                        if (t !in full || tiles[t]?.noted == true) all = false // T638: nothing to read in a note
                        if (z == first) top += t
                    }
                    if (i == 0) forTiles(w, z, own = true) { core += it }
                    if (all) break
                }
            }
            val named = HashMap<TileId, String>()
            val cuts = HashMap<TileId, PackBounds>()
            for ((t, h) in tiles) if (h != null) {
                if (t !in full) box(h)?.let { cuts[t] = it }
                named[t] = (if (t in cuts) "cut:" else if (t !in full) "part:" else "") + stored(h)
            }
            return PickedElevation(tiles, top, core, named, cuts, full, generation, options)
        }

        /** Nothing looked at. */
        fun none(generation: Long) = PickedElevation(LinkedHashMap(), emptySet(), emptySet(), emptyMap(), emptyMap(), emptySet(), generation)

        /** The tiles of zoom [z] under [w]: with [own] under its ground alone, else with its halo and the band. */
        private fun forTiles(w: Window, z: Int, own: Boolean, f: (TileId) -> Unit) {
            val scale = if (z >= w.zoom) (1 shl (z - w.zoom)).toDouble() else 1.0 / (1 shl (w.zoom - z))
            val x0 = w.x * scale
            val y0 = w.y * scale
            val x1 = (w.x + w.width) * scale
            val y1 = (w.y + w.height) * scale
            val m = if (own) -w.halo * scale else {
                val lat = maxOf(abs(WebMercator.yToLat(y0 / TILE, z)), abs(WebMercator.yToLat(y1 / TILE, z))).coerceAtMost(85.0)
                maxOf(EdgeBlend.BAND_M / WebMercator.metersPerPixel(lat, z), if (z < w.zoom) INTERPOLATED else 0.0)
            }
            val n = (1 shl z) - 1
            fun lo(v: Double) = floor((v - m) / TILE).toInt().coerceIn(0, n)
            fun hi(v: Double) = (ceil((v + m) / TILE).toInt() - 1).coerceIn(0, n)
            for (y in lo(y0)..hi(y1)) for (x in lo(x0)..hi(x1)) f(TileId(z, x, y))
        }

        /** Cells beside a window that a wider zoom's interpolation and a shade tile's own halo there read. */
        private const val INTERPOLATED = 4.0
    }
}

/**
 * T568: the elevation tiles decoded lately, by copy, tile and stored size ([PickedElevation.nameAt]), for every request of a tile
 * service: another copy at the same place, or the same one stored again, is another entry, and what is missing is not remembered.
 */
class DecodedTiles(private val decoder: ImageDecoder, private val keep: Int = 64) {
    private val kept = object : LinkedHashMap<String, FloatArray>(keep, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > keep
    }
    private val making = HashMap<String, CompletableFuture<FloatArray?>>()

    /** [key]'s cells, or [read]'s decoded; null where that gives nothing. [read] says false with bytes that will not stay as they are. */
    fun get(key: String, read: () -> Pair<ByteArray, Boolean>?): FloatArray? {
        val mine = CompletableFuture<FloatArray?>()
        val other = synchronized(kept) {
            kept[key]?.let { return it }
            making[key] ?: null.also { making[key] = mine }
        }
        if (other != null) return try { other.get() } catch (e: ExecutionException) { throw e.cause ?: e }
        try {
            val r = read()
            val cells = r?.let { decode(it.first) }
            synchronized(kept) {
                if (cells != null && r.second) kept[key] = cells
                making.remove(key)
            }
            mine.complete(cells)
            return cells
        } catch (e: Throwable) {
            synchronized(kept) { making.remove(key) }
            mine.completeExceptionally(e)
            throw e
        }
    }

    fun decode(bytes: ByteArray): FloatArray =
        if (decoder is ElevationImageDecoder) decoder.elevations(bytes, 256, 256) else decoder.decode(bytes).let { img -> FloatArray(img.argb.size) { Terrarium.elevation(img.argb[it]) } }

    /** Drops them; the bytes dropped. */
    fun trimMemory(): Long = synchronized(kept) { kept.values.sumOf { it.size * 4L }.also { kept.clear() } }
}

/**
 * T568: who makes a contour, shade or sun tile from what a look found, and whether it waits for the network. [source]: an online source
 * is set; [allowed]: it may be asked now; [inMaps]: a map answers elevation tile z/x/y. Pure, tested; `inside` says that the maps'
 * own paths take the tile, `near` that a map lies under it. [mapsOwn]: a browsed tile is known to have the map's own bytes
 * ([ServedTiles.knownMapsOwn]); it is asked for each tile of the ground, so that each one not compared yet is, and for none where no map is.
 */
class PickRule(
    private val source: Boolean, private val allowed: () -> Boolean, private val inMaps: (z: Int, x: Int, y: Int) -> Boolean, private val mapsOwn: (HeldTile) -> Boolean = { false },
) {
    /** The rule for one tile, made from [e]: what is known of its browsed tiles now stays so until it is answered, though they are compared meanwhile. */
    fun over(e: PickedElevation, inside: Boolean): PickRule {
        if (!inside) return this // [onlyMaps] is no without it
        val own = HashSet<HeldTile>()
        e.core { _, h -> if (h != null && mapsOwn(h)) own += h; true }
        return PickRule(source, allowed, inMaps) { h -> own.any { it.copy == h.copy && it.z == h.z && it.x == h.x && it.y == h.y } }
    }

    /** The maps answer the ground of the tile made from [e] by themselves; a copy of their edge tile kept from looking at the map, with the same bytes, is theirs. */
    fun onlyMaps(e: PickedElevation, inside: Boolean): Boolean = inside && e.core { _, h -> h == null || h.ofMap || mapsOwn(h) }

    /**
     * The tile is the pick's: an area holds some of what it reads (beside its ground too, or the lines and the shade would not
     * meet at its border), or online tiles lie beside a map's. Else the maps make it alone, or the online source does: kept by their names as before.
     */
    fun ours(e: PickedElevation, inside: Boolean, near: Boolean): Boolean = e.areas || source && (near || e.maps) && !onlyMaps(e, inside)

    /**
     * The network is asked for what nobody holds outside the maps, and the tile waits for it. Not where the maps have its own ground and only
     * some cells past them are missing: it is made at once from what is held, as a map alone makes it (T602: the picture first).
     */
    fun asks(e: PickedElevation, inside: Boolean): Boolean = lacks(e) && !onlyMaps(e, inside)

    /**
     * Of a tile that does not ask, the elevation tiles nobody holds that are no border; null: each is one. The ground past the maps is as
     * deep as theirs while the network may be asked, and the tile there, which asks, does not fade at this one: nor does this one.
     */
    fun open(e: PickedElevation, inside: Boolean): ((z: Int, x: Int, y: Int) -> Boolean)? =
        if (lacks(e) && onlyMaps(e, inside)) ({ z, x, y -> !inMaps(z, x, y) }) else null

    private fun lacks(e: PickedElevation) = source && e.lacking.any { !inMaps(it.z, it.x, it.y) } && allowed()
}

/**
 * T568: one tile being made on the phone from the pick. [now] looks at what is held ([PickedElevation]); the first look names the
 * tile to be found ([name]) and says what it is made from ([surface]), the look after the making whether it may be kept, and
 * under which name ([keepAs]). [asks]: the network is asked for the tiles nobody holds, so the name says so: the same tile made
 * offline, from wider zooms, is another.
 *
 * [lacks] is that question asked of a look: a tile is missing that the network would be asked for. [ours]: the tile is the pick's to
 * make and keep; what comes from the online source alone is kept with that source's ([alone]).
 *
 * [settled] tells of a tile's bytes that they stay as they are: false for one that is sharpened behind (T404).
 *
 * [open] ([PickRule.open]): what nobody holds there is no border though it is not asked for, and the name says so.
 */
class PickedTile(
    val from: PickedElevation, val asks: Boolean, private val low: Int, private val decoded: DecodedTiles, private val nameHeld: (HeldTile) -> String,
    private val now: () -> PickedElevation, private val lacks: (PickedElevation) -> Boolean, private val ours: (PickedElevation) -> Boolean, private val settled: (HeldTile, ByteArray) -> Boolean = { _, _ -> true },
    private val open: ((z: Int, x: Int, y: Int) -> Boolean)? = null,
) {
    val name: String = nameOf(from, asks)

    /** The last look at what is held, after the making; null before. */
    var after: PickedElevation? = null
        private set

    /** The kept tile of [name] answered: it is what [from] says, and nothing is looked at again. */
    @Volatile var found = false

    /** Something read was gone, or will be another soon: what was made from it is given to the map and not kept. */
    private var unsure = false

    /** [surface] was made, and gave the cells of a held tile. */
    private var made = false
    private var gave = false

    /** The look after the making found the tile to be what it was made from ([keepAs]). */
    var sure = false
        private set

    /** After the making: everything it was made from is the online source's. */
    val alone: Boolean get() = after?.let { !ours(it) } == true

    private fun nameOf(e: PickedElevation, asks: Boolean) = e.name + if (asks) "n" else if (open != null) "h" else ""

    /**
     * What the tile is made from, faded where the depth changes ([DepthBlend]). [fetch] gives the cells of a tile nobody holds, where
     * [fetched] says it is asked for ([asks]); such a one is no border. What it gave is remembered for [keepAs].
     */
    fun surface(fetched: (z: Int, x: Int, y: Int) -> Boolean = { _, _, _ -> false }, fetch: (z: Int, x: Int, y: Int) -> Read? = { _, _, _ -> null }): DepthBlend {
        asked = fetched
        read.clear()
        made = true
        // T638: a note has no cells. Made from what is held it is a gap, and the tiles beside it fade as at any; while the network is asked it is none, as before.
        fun has(z: Int, x: Int, y: Int) = from.has(z, x, y) && (asks || from.at(z, x, y)?.noted != true)
        return DepthBlend(low, HeldTiles.MAX_DEM, has = { z, x, y -> has(z, x, y) || fetched(z, x, y) || open?.invoke(z, x, y) == true }, cut = if (from.hasCuts) from::cut else null) { z, x, y ->
            val h = from.at(z, x, y)
            if (h != null) (if (h.noted) null else read(h, from.nameAt(z, x, y)!!))
            else if (fetched(z, x, y)) TileId(z, x, y).let { t -> if (t !in read) read[t] = fetch(z, x, y); read[t]?.cells } // once: every zoom of the surface sees the same
            else null
        }
    }

    /**
     * [surface] with the network asked for the tiles nobody holds, but where the maps have the ground ([inMaps]). [fetch] gives a tile's
     * bytes and stores it. One that landed since [from] was looked at is read from the phone, so its cells are decoded once.
     */
    fun surfaceOnline(held: HeldTiles?, inMaps: (z: Int, x: Int, y: Int) -> Boolean, fetch: (z: Int, x: Int, y: Int) -> ByteArray?): DepthBlend = surface({ z, x, y -> !inMaps(z, x, y) }) { z, x, y ->
        held?.find(Holdings.Role.DEM, z, x, y)?.takeIf { !it.ofMap }?.let { h -> nameHeld(h).let { n -> read(h, n)?.let { Read(n, it) } } }
            // Named as the look after the making names it, now that it is stored: the first answer of a source tells its version.
            ?: fetch(z, x, y)?.let { b -> Read(ElevationLooks.storedName(held?.online(Holdings.Role.DEM, z, x, y) ?: "cache", b.size.toLong()), decoded.decode(b)) }
    }

    /** The cells of a tile nobody held as the making began, and the name it is stored under now ([PickedElevation.nameAt]). */
    class Read(val name: String, val cells: FloatArray)

    /** What was fetched for the last [surface]; null where nobody gave the tile. */
    private val read = HashMap<TileId, Read?>()
    private var asked: (Int, Int, Int) -> Boolean = { _, _, _ -> false }

    /** The cells of held tile [h], stored under [stored]; null when it gives none after all. */
    fun read(h: HeldTile, stored: String): FloatArray? {
        val cells = decoded.get("$stored/${h.z}/${h.x}/${h.y}") {
            runCatching { h.bytes }.getOrNull()?.let { b -> b to settled(h, b).also { if (!it) unsure = true } } // a map's file may be closed or gone
        }
        if (cells == null) unsure = true else gave = true
        return cells
    }

    /**
     * The name to keep the made tile under, or null: something it was made from has gone or changed meanwhile. Null too where the tile's
     * surface gave the cells of no held tile though one lies under it: it was sampled past what was looked at, and is blank for no
     * reason of the ground's. ([mayReadNothing]: the surface is read in places only, as for the cliffs of a tile.)
     */
    fun keepAs(mayReadNothing: Boolean = false): String? = named(mayReadNothing).also { sure = it != null }

    private fun named(mayReadNothing: Boolean): String? {
        val e = now().also { after = it }
        if (made && !gave && from.under && !mayReadNothing) return null
        if (unsure || !e.names(from, read.mapValues { it.value?.name ?: "-" }) { asked(it.z, it.x, it.y) }) return null
        if (!asks) return name.takeIf { it == nameOf(e, false) }
        return nameOf(e, lacks(e))
    }
}
