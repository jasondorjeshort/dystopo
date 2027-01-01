package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockNeed
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRefreshPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TileSizes
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer

/**
 * T573a: how an area stands by its blocks. Of its [blocks], [missing] are not there whole, and of those [lacking] have a tile that is
 * nowhere on the phone; [newer] have something newer or better at the source, in the layers [newerIn] (null: nobody can say what the
 * source has); [heldBack] of these failed three times. Of the [tiles] asked for [tilesHeld] are on the phone, and [tilesDone] need
 * nothing of an update. [edges] lack only tiles that the area does not reach with its own shape ([OwnGround]), as after
 * an upgrade: those tiles are fetched with the next tap or refresh and count in nothing else here, since nobody who
 * looks at the area lacks them. T573b: [mapLeft] map tiles of about [mapBytesLeft] bytes are still to fetch, edges and newer blocks too, which
 * is what the public host counts. T619: [bytesLeft] are those of both layers, less what the newer blocks replace; both go by how large the area's own tiles are ([TileSizes]). [speaks]: the area's row goes by this; else by its record.
 */
class AreaStanding(
    val blocks: Int, val missing: Int, val lacking: Int, val newer: Int, val heldBack: Int, val tiles: Long, val tilesHeld: Long, val tilesDone: Long,
    val newerIn: Set<BlockLayer>?, val speaks: Boolean, val edges: Int = 0, val mapLeft: Long = 0L, val mapBytesLeft: Long = 0L,
    /** T618: the part of all tiles of its blocks that is here, as [savedPart] counts it and never more than that: what a download at work may show beside it. */
    val saved: Double? = null, val bytesLeft: Long = 0L,
) {
    /** The part of the area that is on the phone; null when it asks for nothing. */
    val share: Double? get() = if (tiles == 0L) null else tilesHeld.toDouble() / tiles

    /** How much of an update is done, 0 to 100: what it does not have to fetch counts from the beginning. */
    val percentDone: Double? get() = if (tiles == 0L) null else tilesDone * 100.0 / tiles

    /** T573b: how many taps the public host wants for the rest of the map; 0: none of it is left. */
    val taps: Int get() = AreaLimit.taps(mapLeft, mapBytesLeft).count

    fun json(): Map<String, Any?> = linkedMapOf(
        "blocks" to blocks, "missing" to missing, "lacking" to lacking, "newer" to newer, "newerIn" to newerIn?.map { it.route }?.sorted(), "heldBack" to heldBack,
        "tiles" to tiles, "tilesHeld" to tilesHeld, "tilesDone" to tilesDone, "edges" to edges, "speaks" to speaks,
        "mapLeft" to mapLeft, "mapBytesLeft" to mapBytesLeft, "bytesLeft" to bytesLeft, "taps" to taps,
    )

    companion object {
        /** Of the blocks [own] by [plan]; [size]: the bytes of a block's tiles in the store, 0 where a map has them, said to the count of the sizes too ([sizeOf]); [ground]: the tiles it reaches itself; [there]: how many of these tiles of a missing block are on the phone already; [known]: whether they show what is newer, asked last; [kept]: an older block for which the source has nothing newer after all (T583b), which counts as current; T625: [renews]: whether the tap under way, or the next one, renews the blocks that are only old by age; if not, they are [newer] and nothing of them is still to come; null: only where no block is missing. */
        fun of(own: BlockSet, plan: BlockPlan, there: (BlockNeed, BlockTiles) -> Int, heldBack: (BlockKey) -> Boolean, ground: (BlockNeed) -> BlockTiles, known: () -> Boolean, speaks: Boolean, size: (BlockNeed, TileSizes.Held) -> Long = { _, _ -> 0L }, kept: (BlockKey) -> Boolean = { false }, renews: Boolean? = true): AreaStanding {
            var blocks = 0
            var missing = 0
            var lacking = 0
            var newer = 0
            var back = 0
            var edges = 0
            var tiles = 0L
            var has = 0L
            var done = 0L
            var mapLeft = 0L
            val left = LongArray(BlockLayer.entries.size) // as estimated
            var replaced = 0L
            val sizes = TileSizes.Held()
            var savedAll = 0L
            var savedHere = 0L
            // T625: of the blocks that are only old by age, as [mapLeft], [left], [replaced] and [done].
            var oldMap = 0L
            val oldLeft = LongArray(BlockLayer.entries.size)
            var oldReplaced = 0L
            var oldTiles = 0L
            val newerIn = HashSet<BlockLayer>()
            for ((key, depth) in own.walk()) {
                val need = plan.needTo(key, depth).let { if (it.state == BlockState.STALE && kept(key)) it.copy(state = BlockState.MET, byAge = false) else it }
                val all = BlockTiles.whole(key, need.depth)
                val n = all.count
                val some = if (need.state == BlockState.MISSING) there(need, all) else n
                val asked = if (need.depth == depth) all else BlockTiles.whole(key, depth) // a block may be asked for deeper than this area wants it
                savedAll += asked.count
                savedHere += if (need.state != BlockState.MISSING) asked.count else if (asked === all) some else there(need, asked)
                val come = if (need.state == BlockState.MISSING) n - some else if (need.state == BlockState.MET) 0 else n
                if (come > 0) {
                    if (key.layer == BlockLayer.MAP) { if (need.byAge) oldMap += come else mapLeft += come }
                    (if (need.byAge) oldLeft else left)[key.layer.ordinal] += BlockRefreshPlan.estimate(need) * come / n
                }
                if (need.state != BlockState.MISSING) size(need, sizes).let { if (come > 0) { if (need.byAge) oldReplaced += it else replaced += it } }
                if (some < n) {
                    val itsOwn = ground(need)
                    if (itsOwn.count == 0 || there(need, itsOwn) == itsOwn.count) {
                        edges++
                        if (itsOwn.count > 0) blocks++
                        tiles += itsOwn.count
                        has += itsOwn.count
                        done += itsOwn.count
                        continue
                    }
                }
                blocks++
                tiles += n
                if (need.state != BlockState.MET && heldBack(key)) back++
                when (need.state) {
                    BlockState.MET -> { has += n; done += n }
                    BlockState.STALE, BlockState.BETTER -> { newer++; newerIn += key.layer; has += n; if (need.byAge) oldTiles += n }
                    BlockState.MISSING -> {
                        missing++
                        if (some < n) lacking++
                        has += some
                        done += some
                    }
                }
            }
            if (renews ?: (missing == 0)) {
                mapLeft += oldMap
                for (i in left.indices) left[i] += oldLeft[i]
                replaced += oldReplaced
            } else done += oldTiles
            val by = sizes.sizes()
            val bytes = BlockLayer.entries.associateWith { by.of(it, left[it.ordinal]) }
            return AreaStanding(blocks, missing, lacking, newer, back, tiles, has, done, newerIn.takeIf { known() }, speaks, edges, mapLeft, bytes.getValue(BlockLayer.MAP), if (savedAll == 0L) null else savedHere.toDouble() / savedAll, bytesLeft = (bytes.values.sum() - replaced).coerceAtLeast(0L))
        }
    }
}

/**
 * T573a: the [AreaStanding] of each area for its row: as the loop counts it ([loop]), which fetches what this says is missing or newer. Without
 * one it is counted here as the download of before did: an area is asked for what that took ([WantedBlocks.Now.commits]), a tile of a mounted
 * map counts by itself, and nothing is newer by its age alone.
 */
internal class AreaStandings(
    private val store: BlockStore,
    private val held: BothStores,
    private val wanted: WantedBlocks,
    /** The copies the source gives now, of the layers whose version it names. */
    private val offered: () -> Map<BlockLayer, String>,
    /** The mounted maps over a ground; null without one. */
    private val maps: (PackBounds) -> Maps?,
    /** The copies whose loose tiles an area may have. */
    private val copiesOf: (Areas.Record, BlockLayer) -> List<String>,
    /** The mover still has the area to pass ([io.github.jasondorjeshort.dystopo.app.blocks.BlockMigration.pending]). */
    private val pending: (String) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    private val loop: ((Areas.Record) -> AreaStanding?)? = null,
    /** Another one once the loop may say something else though no block and no record changed: what it holds back. */
    private val round: () -> Any? = { null },
    /** What a count is timed by, for its rest ([due]): a test's own beside its own [now]. */
    private val nanos: () -> Long = System::nanoTime,
) {
    interface Maps {
        /** Another one after any change of the maps. */
        val id: Any

        /** Whether a map answers the tile whole, or all of it that lies in [ground]. */
        fun stores(layer: BlockLayer, z: Int, x: Int, y: Int, ground: PackBounds): Boolean
    }

    private class Kept(val its: List<Any?>, val near: List<Any?>, val changes: Long, val at: Long, val took: Long, val standing: AreaStanding?)

    /** What a count is made from: what the area and its source are ([its]), and what may change it besides ([near], [CountMemo]). */
    private class From(val its: List<Any?>, val near: List<Any?>, val commits: BlockSet, val generation: Long, val offers: Map<BlockLayer, String>, val mounted: Maps?, val at: Long)

    /** T618: [standing] as far as it is [known]: false while nobody has finished a count that says it; [due]: whether [of] would count it now. */
    class Known(val standing: AreaStanding?, val known: Boolean, val due: CountMemo.Due)

    private val kept = HashMap<String, Kept>()

    /**
     * How [r] stands; null where its record alone says it. Kept until something it is made from differs. Blocks change all the time while
     * something is fetched: then it is made anew only so often that it takes a twentieth of the time.
     */
    fun of(r: Areas.Record): AreaStanding? {
        val from = from(r) ?: return null
        val changes = store.changes
        synchronized(kept) { kept[r.id] }?.takeIf { due(it, from, changes) == CountMemo.Due.NO }?.let { return it.standing }
        val t0 = nanos()
        var standing: AreaStanding? = null
        try {
            standing = if (loop != null) loop.invoke(r) else made(r, from.commits, from.generation, from.offers, from.mounted, from.at)
        } finally {
            val took = (nanos() - t0) / 1_000_000
            synchronized(kept) {
                if (kept.size > MOST) kept.clear()
                kept[r.id] = Kept(from.its, from.near, changes, from.at, took, standing)
            }
        }
        return standing
    }

    /** T618: what [of] said last, without a count. While only the blocks changed, or what may change it besides, that is still what is known. */
    fun known(r: Areas.Record): Known {
        if (r.inBlocks && !Areas.peakNames(r) && !store.listed) return Known(null, known = false, due = CountMemo.Due.NO) // the files are being listed
        val from = from(r) ?: return Known(null, known = true, due = CountMemo.Due.NO)
        val k = synchronized(kept) { kept[r.id] }?.takeIf { it.its == from.its } ?: return Known(null, known = false, due = CountMemo.Due.NOW)
        return Known(k.standing, known = true, due = due(k, from, store.changes))
    }

    /** T618: [standing] is how [r] stands, counted by the pass that finished it: shown until [of] counts it, where nobody has yet. */
    fun finished(r: Areas.Record, standing: AreaStanding) {
        val from = from(r) ?: return
        synchronized(kept) { if (kept[r.id]?.its != from.its) kept[r.id] = Kept(from.its, from.near, changes = -1L, at = from.at, took = 0L, standing = standing) }
    }

    /** One that could not be made is asked for again each time. */
    private fun due(k: Kept, from: From, changes: Long): CountMemo.Due = when {
        k.its != from.its -> CountMemo.Due.NOW
        k.near != from.near || k.standing == null || k.changes != changes && from.at - k.at !in 0 until REST * k.took -> CountMemo.Due.CHANGED
        else -> CountMemo.Due.NO
    }

    /** Null where the record alone says it. */
    private fun from(r: Areas.Record): From? {
        if (!r.inBlocks || Areas.peakNames(r) || pending(r.id) || !store.listed) return null
        val want = wanted.now()
        val commits = want.commits ?: return null
        val offers = offered()
        val mounted = maps(r.area.bounds)?.takeUnless { RoadsLayer.roadsOnly(r.area) }
        val at = now()
        return From(
            OfflineMapList.countedAs(r) + listOf(offers, mounted?.id),
            listOf(r.pinned, want.generation, at / HOUR_MS, round()), commits, want.generation, offers, mounted, at,
        )
    }

    private fun made(r: Areas.Record, commits: BlockSet, generation: Long, offered: Map<BlockLayer, String>, mounted: Maps?, at: Long): AreaStanding {
        val offers = offered.mapValues { (l, copy) ->
            BlockGather.metaOf(copy).let { SourceOffer(it.dataset, it.version, if (l == BlockLayer.MAP && it.dataset == PUBLIC_MAP) BlockPick.RANK_PUBLIC else null) }
        }
        val ground = r.area.bounds
        fun ofMaps(key: BlockKey): List<BlockCopy> {
            var depth: Int? = null
            for (z in key.z..(commits.depth(key) ?: return emptyList())) {
                val n = z - key.z
                if (!(0 until (1 shl 2 * n)).all { i -> mounted!!.stores(key.layer, z, (key.x shl n) + (i and ((1 shl n) - 1)), (key.y shl n) + (i shr n), ground) }) break
                depth = z
            }
            return listOfNotNull(depth?.let { BlockCopy("map", "map", it, 0, origin = BlockOrigin.PACK) })
        }
        fun there(need: BlockNeed, all: BlockTiles): Int {
            val key = need.key
            var ofMap = BlockTiles()
            if (mounted != null) BlockTiles.forEach(key, need.depth) { z, x, y -> if (mounted.stores(key.layer, z, x, y, ground)) ofMap = ofMap.plus(BlockTiles.index(key, z, x, y)) }
            var most = (all - (all - ofMap)).count
            for (copy in (store.files(key).map { it.copyName } + listOfNotNull(offered[key.layer]) + copiesOf(r, key.layer)).distinct()) {
                if (io.github.jasondorjeshort.dystopo.app.online.BothStores.isAny(copy)) continue // several copies in one: here each is counted by itself
                val left = all - held.inBlocks(copy, key) - ofMap
                if (left.count == 0) return all.count
                val rest = ArrayList<Triple<Int, Int, Int>>()
                BlockTiles.forEach(key, need.depth) { z, x, y -> if (left.has(BlockTiles.index(key, z, x, y))) rest += Triple(z, x, y) }
                most = maxOf(most, all.count - held.loose.hasEach(copy, rest, key.layer.ext).count { !it })
            }
            return most
        }
        // A block that this source gave before it named versions: only the record knows whether that is older (T398).
        var unnamed = false
        fun ofStore(key: BlockKey): List<BlockCopy> = store.copies(key).map { it.copy }.onEach { if (it.version.name == null && it.origin == BlockOrigin.SOURCE && it.dataset == offers[key.layer]?.dataset) unnamed = true }
        val plan = BlockPlan(commits, generation, at, copies = { k -> ofStore(k) + if (mounted == null) emptyList() else ofMaps(k) }, offer = { offers[it.layer] }, builtMs = BlockClock.WRITTEN_MS)
        val own = OwnGround(AreaAsk.of(r.area))
        return AreaStanding.of(wanted.asks(r), plan, ::there, heldBack = { false }, ground = { own.tiles(it.key, it.depth) }, known = { r.blocksOnly && !unnamed && BlockLayer.entries.all { it in offers } }, speaks = r.goesByBlocks, size = store::sizeOf)
    }

    private companion object {
        val PUBLIC_MAP = "${OnlineFetcher.keyFor(DirectSources.SERVER)}/${BlockLayer.MAP.route}"
        const val HOUR_MS = 3_600_000L
        const val REST = 20
        const val MOST = 500
    }
}

/**
 * T573b: the part of the tiles that [own] means which is on the phone, whatever its version and wherever it lies; [held]: how many of a row are.
 * So an unfinished area's share is counted over the tiles that its taps are for ([AreaStanding.mapLeft]). Null: it means none.
 */
internal fun savedPart(own: BlockSet, held: (layer: BlockLayer, z: Int, y: Int, x0: Int, x1: Int) -> Long): Double? {
    var has = 0L
    for (layer in BlockLayer.entries) own.forEachRow(layer) { z, y, x0, x1 -> has += held(layer, z, y, x0, x1) }
    val all = BlockLayer.entries.sumOf { own.tiles(it) }
    return if (all == 0L) null else has.toDouble() / all
}

/**
 * T611: the tiles that [Areas.coverage] counts of [r], by layer and zoom: for an area that this app made those the loop asks for ([asked], the source's
 * own). An older app's was fetched by its [manifest], a margin of one tile at every zoom, which the loop neither asks for nor keeps: of that the tiles
 * that the area reaches itself. So one that was whole by its manifest is whole still. An area that keeps nothing in blocks, or that this app cannot
 * read, goes by its manifest.
 */
internal fun countedTiles(r: Areas.Record, manifest: AreaManifest, asked: (AreaAsk) -> BlockSet): Map<BlockLayer, Map<Int, TileSet>> {
    val listed = manifest.items.filterIsInstance<TilesItem>().mapNotNull { i -> BlockLayer.entries.firstOrNull { it.route == i.route }?.let { it to i.tiles } }.toMap()
    val ask = keptAsk(r)?.takeIf { r.opaque == null } ?: return listed
    if (r.madeInBlocks) return asked(ask).let { own -> BlockLayer.entries.associateWith { own.tileSets(it, (0..it.deepest).toSet()) } }.filterValues { it.isNotEmpty() }
    val ground = OwnGround(ask)
    return listed.mapValues { (_, byZoom) -> byZoom.mapValues { (z, _) -> ground.tiles(z) } }
}

/**
 * T611: the share that [Areas.coverage] says where [have] of [of] tiles are on the phone, in thousandths; 1.0 only for all of them. [lacks], asked only
 * then: the loop finds one that is nowhere (a map's cut tile counts as here).
 */
internal fun coverageShare(have: Long, of: Long, lacks: () -> Boolean): Double? = when {
    of == 0L -> null
    have < of -> minOf(0.999, Math.round(have * 1000.0 / of) / 1000.0)
    lacks() -> 0.999
    else -> 1.0
}

/**
 * T573b: the bytes of the tiles of [key] in its blocks, each tile's in the newest that has it; 0: there is none. Two files of a block lie side by side
 * after a commit whose folder could not be synced, and where the newer has not all that an area wants of the older ([BlockStore.commit]).
 */
internal fun BlockStore.sizeOf(key: BlockKey): Long {
    var seen = BlockTiles()
    var n = 0L
    for (f in files(key)) if (!f.staged) {
        n += bytesOf(f, but = seen)
        seen += tilesOf(f)
    }
    return n
}

/**
 * T619: the bytes of what the blocks have of [n], as deep as it is wanted, counted into [into] as well: so the row, Edit shape and the budget go by the same
 * tiles. A block that the source has better, of another dataset it may be, says nothing of those to come.
 */
internal fun BlockStore.sizeOf(n: BlockNeed, into: TileSizes.Held): Long {
    val whole = BlockTiles.whole(n.key, n.depth)
    var seen = BlockTiles()
    var bytes = 0L
    for (f in files(n.key)) if (!f.staged) {
        bytes += bytesOf(f, to = n.depth, but = seen)
        seen += tilesOf(f)
    }
    if (bytes == 0L || n.state == BlockState.BETTER) return bytes
    val has = whole - (whole - seen)
    var estimate = 0L
    if (has == whole) estimate = BlockRefreshPlan.estimate(n)
    else BlockTiles.forEach(n.key, n.depth) { z, x, y -> if (has.has(BlockTiles.index(n.key, z, x, y))) estimate += AreaManifest.estimate(n.key.layer.route, z) }
    into.add(n.key.layer, has.count, bytes, estimate)
    return bytes
}

/** T573a: whether blocks can say how this area stands: it lies in them, or a map under it went ([Areas.Record.byBlocks]). */
internal val Areas.Record.inBlocks: Boolean get() = pack == null && opaque == null && (blocksOnly || byBlocks)

/** T573a: whether they say it for its row: one that is finished and kept. Any other's record knows more: why it stopped, what waits. */
internal val Areas.Record.goesByBlocks: Boolean get() = inBlocks && pinned && state == "done" && raise == null

/**
 * T573a: the areas among [all] whose rows go by their blocks from now on, since a map that lay over [ground] is gone. A finished area that
 * an older app fetched beside that map has holes where the map answered, and its record does not know of them.
 */
internal fun leftByMap(all: List<Areas.Record>, ground: PackBounds): List<String> = all.filter { r ->
    r.pack == null && r.opaque == null && r.state == "done" && !r.inBlocks && !Areas.peakNames(r) && r.area.bounds.touches(ground)
}.map { it.id }

internal fun PackBounds.touches(o: PackBounds): Boolean = minLon < o.maxLon && o.minLon < maxLon && minLat < o.maxLat && o.minLat < maxLat

/** T573a: what [Areas.older] says, by the blocks; null where they do not say it: the row goes by the record, or the source names no versions. Pure. */
internal fun outdatedBy(s: AreaStanding?): List<String>? = s?.takeIf { it.speaks }?.newerIn?.mapNotNull { OnlineFetcher.VERSION_OF[it.route] }?.sorted()

/** T573a: the maps [tiles] has open, those over [ground], as the downloads ask them for a tile they skip. */
internal class MountedMaps(private val held: HeldTiles, override val id: Any, private val over: List<Pair<BlockLayer, PackBounds>>) : AreaStandings.Maps {
    constructor(tiles: TileService, ground: PackBounds) : this(
        tiles.held, System.identityHashCode(tiles), // not the maps themselves, which close
        tiles.packs.regions.filter { !MapFiles.isGivenUp(it.name) }.flatMap { r -> // T585: not a file's map that is updated from the source
            listOfNotNull(r.osmCoverage?.let { BlockLayer.MAP to it.bounds }, r.demCoverage?.let { BlockLayer.ELEVATION to it.bounds }) }.filter { it.second.touches(ground) },
    )

    override fun stores(layer: BlockLayer, z: Int, x: Int, y: Int, ground: PackBounds): Boolean =
        PackPrecedence.tileBounds(z, x, y).let { t -> over.any { (l, b) -> l == layer && b.touches(t) } } && held.mapStores(Holdings.Role.of(layer), z, x, y, listOf(ground))
}
