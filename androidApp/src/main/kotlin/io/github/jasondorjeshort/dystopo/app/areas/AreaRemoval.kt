package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.Areas.Lowering
import io.github.jasondorjeshort.dystopo.app.areas.Areas.Record
import io.github.jasondorjeshort.dystopo.app.areas.Areas.Removal
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.AskReason
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.areas.Want

/*
 * T571: what unpins, removes and frees, moved out of [Areas] as it was: pin and unpin, Dismiss, Remove, a change of detail and
 * the bytes each would free, the bytes the pins hold by kind, and the pure rules behind them. Functions on [Areas], so a caller
 * names them as before; the records, the pins made from them and the lock (`synchronized(this)`, the [Areas] object) stay there.
 */

private val app: DystopoApp get() = DystopoApp.instance

/** Pins or unpins [id]; unpinned tiles rejoin the cache's LRU order (and go first when it is over its cap). */
fun Areas.pin(id: String, on: Boolean): Record {
    val r = get(id) ?: throw NoSuchElementException("no area '$id'")
    check(r.opaque == null) { "area ${r.name}: ${NeedsNewerApp.USER_SENTENCE}" } // T140: kept as it is
    check(r.pack == null) { "area ${r.name} is the pack ${r.pack}: $PACK_NOTE" } // T91: pinning one did nothing either
    val n = update(r.id) { it.copy(pinned = on) }!!
    if (!on) dropUnheld() // T95: its tiles of an older version are reachable no more
    return n
}

/**
 * T106 (a T91 follow-up): Dismiss on an area whose download failed, was cut short or was refused: the message goes. An
 * area with nothing on the phone (no tile of its manifest) is removed; any other keeps what it has, `done` when every
 * tile is there, else `partial` (Retry finishes it). Returns the record, or null when it was removed.
 */
fun Areas.dismiss(id: String): Record? {
    val r = get(id) ?: throw NoSuchElementException("no area '$id'")
    check(r.opaque == null) { "area ${r.name}: ${NeedsNewerApp.USER_SENTENCE}" } // T140
    check(r.state != "downloading" || AreaDownload.job?.let { it.id == r.id && it.running } != true) { "area ${r.name} is downloading; DELETE /areas/download first" }
    // T386: a raise's message goes and the area stays at the detail it holds whole, the raise left to Start.
    if (r.raise != null) return update(r.id) { it.copy(state = "done", error = null, cancelled = false, raise = it.raise?.copy(deferred = true)) }
    val share = (coverage(r)["share"] as? Number)?.toDouble()
    return when (val next = dismissedState(r.pack != null, share, r.bytes, r.state)) {
        null -> { remove(r.id); null }
        else -> update(r.id) { it.copy(state = next, error = null) }
    }
}

/** T95: the fetcher's [OnlineFetcher.dropUnheld] after the pins changed (an area refreshed, unpinned or removed). */
fun Areas.dropUnheld(): Int = runCatching { OnlineService.get(app).fetcher?.dropUnheld() ?: 0 }.getOrDefault(0)

/**
 * Removes [id]: a pack-backed area deletes its pack; a corridor's tiles that no other pinned area holds are
 * dropped from the cache. Returns what went; the caller's thread does the work, so this takes as long as the deletes.
 *
 * T221: the row stays, reading "Removing" with its progress ([removals]), until the tiles are gone; they go in chunks
 * with a counter ([TileCache.clearWhere]), and each chunk asks the pins again, so a tile another pinned area holds stays,
 * even one it pinned during the removal. **A kill mid-removal** (T573a): what the area alone wanted in blocks is written down before the
 * record leaves the list ([Areas.letGo]), and the next start deletes the rest of it before anything is fetched. The row is in memory only and
 * is gone by then; the loose tiles not deleted yet are no longer pinned, so they are ordinary entries the cache budget evicts, as a kill left
 * them before T221. Where the phone cannot write, the area stays as it is and the reason is thrown ([NOTHING_CHANGED]).
 * [chunkDelayMs] waits after each chunk (`DELETE /areas/{id}?chunkDelayMs=` only), so a screenshot can catch the row.
 * [ended] (T573c): not the user removes it, but these trips ask for it no more: where another trip or the user does, only their asks go (`kept`).
 */
fun Areas.remove(id: String, chunkDelayMs: Long = 0, ended: Set<String>? = null): Map<String, Any?> {
    val r = get(id) ?: throw NoSuchElementException("no area '$id'")
    if (ended == null || (tripsFor(r) - ended).isEmpty()) io.github.jasondorjeshort.dystopo.app.routing.RoutePieces.refreshing(r.id, auto = false) // T578b: what goes with it is the user's change
    val t0 = System.currentTimeMillis()
    var letGo: ReleaseLog.Entry? = null
    var kept = false
    try {
        val entry = letGo(if (ended == null) ReleaseLog.Kind.REMOVE else ReleaseLog.Kind.TRIP, r.id) { all ->
            val left = if (ended == null) all.filter { it.id != r.id } else withoutTrips(all, r.id, ended)
            kept = left.any { it.id == r.id }
            if (!kept) removals = removals + Removal(r, t0) // before the record leaves [list], so the row never blinks
            left
        }
        letGo = entry
        if (kept) return linkedMapOf("kept" to r.id, "ended" to ended?.toList(), "ms" to System.currentTimeMillis() - t0)
        AreaLoop.removed(r.id) // T573a: its download ends, and its tap goes with it
        val takeManifest = {
            if (!ownManifest(r, all())) null else manifest(r.id).also { // T151: read before the file goes (it was deleted first, so the manifest was always remade)
                manifestFile(r.id).delete()
                java.io.File(manifestFile(r.id).path + io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile.TMP_SUFFIX).delete() // T573c: what a kill in its write left
            }
        }
        // T573c: a sky view's read writes its manifest and its row under this lock, so the file here is the removed row's or, with a new row of its id, that one's.
        val items = itemsAtRemove(r, if (peakNames(r)) synchronized(this) { takeManifest() } else takeManifest(), ::manifestOf)
        AreaDownload.fetchedFile(r.id).delete() // T443b
        raiseManifestFile(r.id).delete() // T386
        AreaDownload.updateManifestFile(r.id).delete() // T407
        AreaDownload.partManifestFile(r.id).delete() // T417
        synchronized(manifestMemo) { manifestMemo.remove(r.id) }
        var tilesDeleted = 0
        var pack: Map<String, Any?>? = null
        if (r.pack != null && PackManager.get(app).find(r.pack) != null) pack = runCatching { PackManager.get(app).delete(r.pack) }.getOrElse { mapOf("error" to it.message) }
        val cache = OnlineService.get(app).cache
        // T572a: its blocks first, then what lies loose; the row counts both.
        val blockTiles = if (entry == null) 0 else AreaLoop.free(entry) { done, total -> progress(r, done, total); if (chunkDelayMs > 0) Thread.sleep(chunkDelayMs) }
        if (items != null) {
            // T151: one pass over the cache's index, each key looked up in the manifest's rows; before, every tile of the
            // manifest was a prefix scan of the whole index (123 s for a cancelled France download of 934 tiles).
            val byPrefix = HashMap<String, TilesItem>()
            for (item in items) for (p in keyPrefixes(item.route, r.source)) byPrefix[p] = item
            // T573c: a sky view's names stay where another view read them, or reads them while this runs.
            val reads: (() -> List<Pair<Set<String>, Map<Int, TileSet>>>)? = if (peakNames(r)) ({ io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.heldWithout(r) }) else null
            tilesDeleted = clearLeft(cache, byPrefix, reads, Areas::isPinned) { done, total ->
                progress(r, blockTiles + done, blockTiles + total)
                if (chunkDelayMs > 0 && total > 0) Thread.sleep(chunkDelayMs)
            }
        }
        val unheld = dropUnheld() // T95: and its tiles of an older version that no other area holds
        // T434: a record that held z7 tiles (a roads row) leaves B's fingerprint: B is built again without them, or dropped.
        if (r.pack == null && r.area.osmZooms()?.contains(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.ZOOM) == true) {
            runCatching { io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.Roads.changed(app) }
        }
        runCatching { RoadsRows.afterAreaRemoved(r) } // T434: a row its tap brought, not yet on the phone, goes with the last area
        return linkedMapOf("removed" to r.id, "tilesDeleted" to tilesDeleted + unheld + blockTiles, "blockTiles" to blockTiles, "pack" to pack, "ms" to System.currentTimeMillis() - t0)
    } finally {
        letGo?.let(AreaLoop::giveBack)
        synchronized(this) { removals = removals.filter { it.record !== r } }
    }
}

/** Whether [key] is a tile that the [areas] hold, or one of the sky views' kept reads whose discs [peaks] are: those pin their own route alone (T403). */
internal fun pinnedBy(key: String, areas: AreaPins, peaks: AreaPins): Boolean =
    areas.isPinned(key) || (key.split('/').getOrNull(1) == io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE && peaks.isPinned(key))

/** T573c: which of the tiles of an area that goes stay: those [pinned]; of a sky view's names those that the other kept [reads] hold, and no other. Pure, tested. */
internal fun keptAtRemove(reads: List<Pair<Set<String>, Map<Int, TileSet>>>?, pinned: (String) -> Boolean): (String) -> Boolean =
    if (reads == null) pinned else { key ->
        val copy = key.split('/').dropLast(3)
        val (z, x, y) = AreaPins.tileOf(key) ?: Triple(-1, 0, 0)
        if (copy.lastOrNull()?.substringBefore('@') != io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE) pinned(key)
        else reads.any { (copies, tiles) -> copy.joinToString("/") in copies && tiles[z]?.contains(x, y) == true }
    }

/** T573c: the tiles that the Remove of [r] looks for among the loose ones: those of its manifest [m], else of the one [made] for its shape; null for none.
 *  Of a sky view without a manifest every name in its disc: the one made for its shape would list map tiles. Pure, tested. */
internal fun itemsAtRemove(r: Areas.Record, m: AreaManifest?, made: (Areas.Record) -> AreaManifest?): List<TilesItem>? =
    if (m == null && io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(r)) listOf(TilesItem(io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE, "pbf", "/osm/{z}/{x}/{y}.pbf", AreaPins.cover(r.area), 0))
    else (m ?: made(r))?.items?.filterIsInstance<TilesItem>()

/** T573c: the sky views whose names stay when the view [gone] goes, of the list [now]: all but itself. One of its id is another row, made again since. Pure, tested. */
internal fun viewsWithout(gone: Areas.Record, now: List<Areas.Record>): List<Areas.Record> =
    now.filter { it !== gone && io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(it) }

/** T573c: whether the manifest under the id of [r], which goes, is its own to read and delete, by the list [now]: not where a sky view was made again under that id. Pure, tested. */
internal fun ownManifest(r: Areas.Record, now: List<Areas.Record>): Boolean = !io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord(r) || now.none { it.id == r.id }

/** T573c: the loose tiles [byPrefix] of an area that goes leave the [cache], but for those that stay ([keptAtRemove]); the [reads] are asked again before each chunk, outside the cache's lock. Tested. */
internal fun clearLeft(
    cache: TileCache, byPrefix: Map<String, TilesItem>, reads: (() -> List<Pair<Set<String>, Map<Int, TileSet>>>)?, pinned: (String) -> Boolean,
    chunk: Int = TileCache.CLEAR_CHUNK, onChunk: (Int, Int) -> Unit = { _, _ -> },
): Int {
    var stays = keptAtRemove(reads?.invoke(), pinned)
    val next: (Int, Int) -> Unit = { done, total ->
        onChunk(done, total)
        if (reads != null) stays = keptAtRemove(reads(), pinned)
    }
    return cache.clearWhere(chunk, next, removalMatcher(byPrefix) { stays(it) })
}

/** T573c: the trips that ask for [r], by its want [w]; one without a want of its own shape is asked for by the trip it names. */
internal fun tripsOf(r: Areas.Record, w: Want?): Set<String> = asksOf(w).filter { it.reason == AskReason.TRIP }.mapNotNullTo(HashSet()) { it.tripId }.also { s -> r.tripId?.let(s::add) }

/** T573c: whether [trip] alone asks for [r]. No where its want is not known: nothing is then cancelled or unpinned that another may ask for. */
internal fun onlyTrip(r: Areas.Record, w: Want?, trip: String): Boolean = asksOf(w).isNotEmpty() && tripsOf(r, w) == setOf(trip) && !othersAsk(r, w, trip)

/** T573c: whether somebody other than [trip] is known to ask for [r]. */
internal fun othersAsk(r: Areas.Record, w: Want?, trip: String): Boolean = asksOf(w).any { it.reason != AskReason.TRIP } || (tripsOf(r, w) - trip).isNotEmpty()

/** T573c: whether [r] is a trip's corridor: trips ask for it and nobody else. An area that the user asked for stays his when a trip joins it. */
internal fun tripsAlone(r: Areas.Record, w: Want?): Boolean = tripsOf(r, w).isNotEmpty() && asksOf(w).all { it.reason == AskReason.TRIP }

/** T573c: who asks for [r] by its record alone, where its want is not known. */
internal fun askByRecord(r: Areas.Record): Ask = r.tripId?.let(Ask::trip) ?: Ask.USER

/** One that a newer app wrote names a trip in its record alone; its want's ask stands for nothing. */
private fun asksOf(w: Want?): List<Ask> = w?.takeIf { it.opaque == null && it.record == null }?.asks.orEmpty()

/** T573c: the trips [ended] ask for the area [id] no more; whether it went with them. Not on the UI thread. */
internal fun Areas.endTrips(id: String, ended: Set<String>): Boolean = "removed" in remove(id, ended = ended)

/** T573c: the list [all] once the trips [ended] ask for the area [id] no more: without it where nobody else does. */
internal fun tripsEnded(all: List<Areas.Record>, id: String, ended: Set<String>, book: WantBook): List<Areas.Record> =
    book.endTrips(all, id, ended) ?: all.filter { it.id != id }

/** T572a: whether copy `<source>/<route>[@<version>]` is one [r]'s tiles may lie under. */
private fun Areas.itsCopies(r: Record): (io.github.jasondorjeshort.dystopo.areas.BlockLayer, String) -> Boolean {
    val of = io.github.jasondorjeshort.dystopo.areas.BlockLayer.entries.associateWith { keyPrefixes(it.route, r.source).toSet() }
    return { layer, copy -> copy in of.getValue(layer) }
}

/** T221: the counter of [r]'s removal, from [TileCache.clearWhere]. */
private fun Areas.progress(r: Record, done: Int, total: Int) = synchronized(this) {
    removals = removals.map { if (it.record === r) it.copy(done = done, total = total) else it }
}

// T386
/** T386: the key prefixes of [items]' routes for [r]'s source, to the item ([removalMatcher]'s input). */
internal fun Areas.byPrefixOf(items: List<TilesItem>, r: Record): Map<String, TilesItem> {
    val out = HashMap<String, TilesItem>()
    for (item in items) for (p in keyPrefixes(item.route, r.source)) out[p] = item
    return out
}

/**
 * T386: the pins of every pinned area but [id] (and navigation's), so a tile only [id] holds reads unpinned. Takes no lock:
 * the tile cache asks it under its own lock (as it asks [isPinned]).
 */
private fun Areas.pinsWithout(id: String): AreaPins {
    awaitLoaded()
    val p = pinInputs
    val keep = p.covers.indices.filter { i -> i >= p.ids.size || p.ids[i] != id }
    return AreaPins(keep.map { p.covers[it] }, keep.map { p.versions.getOrElse(it) { emptyMap() } }, keep.map { p.demTops.getOrNull(it) }, keep.map { p.shallow.getOrNull(it) == true })
}

/** T386: [pinsWithout] of [id], made again only when the pins changed (a new [current]), so a chunk's second ask sees new pins. */
@Volatile private var othersMemo: Triple<String, AreaPins, AreaPins>? = null

internal fun Areas.pinnedByOthers(id: String): AreaPins {
    val now = current
    othersMemo?.takeIf { it.first == id && it.second === now }?.let { return it.third }
    return pinsWithout(id).also { othersMemo = Triple(id, now, it) }
}

/**
 * T386: the bytes of [r]'s manifest tiles in the cache (any pin), or null when they cannot be counted now. Waits for the
 * cache's index to be whole (off the main thread): a lower or a raise counts the area again after it.
 */
fun Areas.countBytes(r: Record): Long? = runCatching {
    val m = manifest(r.id) ?: return null
    OnlineService.get(app).cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefixOf(m.items.filterIsInstance<TilesItem>(), r)) { false }) +
        blockBytes(OnlineService.get(app).blocks, wantedBlocks.of(r), itsCopies(r)) // T572a
}.onFailure { Log.w(TAG, "counting ${r.name} failed", it) }.getOrNull()

/**
 * T386: what freeing [dropped] of [r] takes, before anything changes: `own` the bytes of those tiles in the cache, `freed` the
 * ones no other area or pin holds (what goes). From the cache when its index is whole (and [count]), else the estimate
 * ([io.github.jasondorjeshort.dystopo.areas.DetailChange.estimateOf]) for both, `counted` false.
 */
fun Areas.droppedBytes(r: Record, dropped: List<TilesItem>, count: Boolean = true): Map<String, Any?> {
    val cache = OnlineService.get(app).cache
    if (dropped.isEmpty()) return linkedMapOf("own" to 0L, "freed" to 0L, "counted" to true)
    if (count && cache.ready) runCatching {
        val byPrefix = byPrefixOf(dropped, r)
        val others = pinsWithout(r.id)
        val own = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { false })
        val freed = cache.bytesWhere(pinned = null, matches = removalMatcher(byPrefix) { others.isPinned(it) })
        // T572a: of its blocks the levels from the first dropped zoom on, and of those what no other area wants
        val from = { layer: io.github.jasondorjeshort.dystopo.areas.BlockLayer -> dropped.filter { it.route == layer.route }.mapNotNull { it.tiles.keys.minOrNull() }.minOrNull() }
        val blocks = OnlineService.get(app).blocks
        val mine = wantedBlocks.of(r)
        val rest = WantedBlocks { list.filter { it.id != r.id } }.now().most
        return linkedMapOf("own" to own + blockBytes(blocks, mine, itsCopies(r), from), "freed" to freed + blockBytes(blocks, mine, itsCopies(r), from, other = rest), "counted" to true)
    }.onFailure { Log.w(TAG, "counting the tiles a change frees failed", it) }
    val est = droppedEstimate(dropped, AreaLoop.asked(io.github.jasondorjeshort.dystopo.areas.AreaAsk.of(r.area)))
    return linkedMapOf("own" to est, "freed" to est, "counted" to false)
}

/** T573a: about how many bytes the zooms of [dropped] take in an area that asks for [asked]. Pure, tested. */
internal fun droppedEstimate(dropped: List<TilesItem>, asked: io.github.jasondorjeshort.dystopo.areas.BlockSet): Long =
    io.github.jasondorjeshort.dystopo.areas.BlockLayer.entries.sumOf { layer ->
        val zooms = dropped.filter { it.route == layer.route }.flatMapTo(HashSet()) { it.tiles.keys }
        asked.tilesByZoom(layer).entries.sumOf { (z, n) -> if (z in zooms) n * io.github.jasondorjeshort.dystopo.areas.AreaManifest.estimate(layer.route, z) else 0L }
    }

/**
 * T386: [r] at [change]'s target, its shape kept: what the change frees is counted first (the cache's index waited for when it
 * is not whole: the row reads "Counting the map tiles" meanwhile, and a walk held while the app is off the screen waits, not
 * fails), then the record is re-keyed ([rekey], with [raise] for a raise) and the tiles of the dropped zooms that no other
 * area or pin holds leave the cache in chunks ([TileCache.clearWhere], the pins asked again for each chunk), then the area's
 * bytes are counted again. Nothing is fetched. A kill midway leaves the record re-keyed; its blocks go at the next start and the loose tiles not
 * yet deleted are unpinned, as an area's removal leaves them. [chunkDelayMs] slows the deletes for a frame.
 */
fun Areas.applyDetail(r: Record, change: io.github.jasondorjeshort.dystopo.areas.DetailChange.Change, raise: Record.Raise?, chunkDelayMs: Long = 0): Pair<Record, Map<String, Any?>> {
    val t0 = System.currentTimeMillis()
    val old = manifest(r.id) ?: manifestOf(r) ?: throw IllegalStateException("area ${r.name} has no manifest")
    val dropped = io.github.jasondorjeshort.dystopo.areas.DetailChange.droppedItems(old, change)
    val target = change.target
    val label = io.github.jasondorjeshort.dystopo.app.areas.detailLabel(target)
    val lowering = dropped.isNotEmpty()
    if (lowering) synchronized(this) { lowerings = lowerings + Lowering(target.id, label, t0) }
    var letGo: ReleaseLog.Entry? = null
    try {
        val cache = OnlineService.get(app).cache
        val waitedForIndex = !cache.ready
        val before = if (lowering) try {
            cache.awaitReady("a change of detail") // T379: a held walk is no stall; the row says the tiles are counted
            droppedBytes(r, dropped)
        } catch (e: Exception) {
            throw IllegalStateException("the map tiles could not be counted: ${e.message}")
        } else droppedBytes(r, dropped)
        val bytesBefore = r.bytes
        val (n, entry) = rekey(r, target, io.github.jasondorjeshort.dystopo.areas.DetailChange.rekeyed(old, change), raise)
        letGo = entry
        var deleted = 0
        fun counting(done: Int, total: Int) = synchronized(this) { lowerings = lowerings.map { if (it.id == n.id) it.copy(done = done, total = total) else it } }
        val blockTiles = if (entry == null) 0 else AreaLoop.free(entry) { done, total -> counting(done, total); if (chunkDelayMs > 0) Thread.sleep(chunkDelayMs) } // as a removal's
        if (lowering) deleted = blockTiles + cache.clearWhere(
            onChunk = { done, total ->
                counting(blockTiles + done, blockTiles + total)
                if (chunkDelayMs > 0 && total > 0) Thread.sleep(chunkDelayMs)
            },
            // Not [isPinned]: the area's own cover still holds the tiles below its new deepest zoom (an overzoomed view,
            // AreaPins), so the dropped zooms' tiles are asked of every other pin, read again whenever the pins change.
            matches = removalMatcher(byPrefixOf(dropped, n)) { k -> pinnedByOthers(n.id).isPinned(k) },
        )
        val m = manifest(n.id)
        val counted = if (lowering || raise != null) countBytes(n) else null
        val after = update(n.id) { it.copy(bytes = counted ?: (it.bytes - ((before["own"] as? Long) ?: 0L)).coerceAtLeast(0L), tiles = m?.tileCount ?: it.tiles, estimateBytes = if (m == null) it.estimateBytes else areaFetch(askedOf(it.area, it.source), null).bytes) } ?: n
        val unheld = if (lowering) dropUnheld() else 0
        return after to linkedMapOf(
            "id" to after.id, "fromId" to r.id, "detail" to io.github.jasondorjeshort.dystopo.areas.AreaDetail.of(after.area)?.key, "zooms" to listOf(after.area.minZoom, after.area.maxZoom),
            "demMaxZoom" to after.area.demMaxZoom, "bytesBefore" to bytesBefore, "bytes" to after.bytes, "bytesCounted" to (counted != null),
            "freedBytes" to before["freed"], "ownDroppedBytes" to before["own"], "tilesDeleted" to deleted + unheld, "waitedForIndex" to waitedForIndex,
            "dropped" to dropped.associate { it.route to it.tiles.keys.sorted() }, "ms" to System.currentTimeMillis() - t0,
        )
    } finally {
        letGo?.let(AreaLoop::giveBack)
        if (lowering) synchronized(this) { lowerings = lowerings.filter { it.id != target.id } }
    }
}
// end T386

// T421 (ADR 0075, "Every holding listed"): what the pins hold, by kind
@Volatile private var tripMemo: Triple<AreaPins, Long, Long>? = null

@Volatile private var peakMemo: Triple<List<Pair<String, AreaPins>>, Long, Map<String, Long>>? = null

/**
 * T421b: the bytes each kept peak read's pins hold in the online cache (its tiles under [OnlinePeaks.ROUTE]), by record id: the
 * size of its Offline maps row, so the rows add up to [budgetBytes]. A tile two reads share counts for the first of them only.
 * Its record's `bytes` counted what the read fetched and copied, which drifted from what the cache holds (a viewshed read of
 * 378 kB held 1.47 MB). Null while the cache's index is built (never waits); counted again only when the reads or the pinned
 * bytes change. Any thread but the UI one.
 */
fun Areas.peakBytes(): Map<String, Long>? {
    val each = peakEach
    if (each.isEmpty()) return emptyMap()
    val cache = OnlineService.get(app).cache
    if (!cache.ready) return null
    val pinnedNow = cache.pinnedBytes
    peakMemo?.takeIf { it.first === each && it.second == pinnedNow }?.let { return it.third }
    val route = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE
    val out = LinkedHashMap<String, Long>()
    for ((i, e) in each.withIndex()) {
        val earlier = each.subList(0, i).map { it.second }
        out[e.first] = cache.bytesWhere(pinned = true) { k -> k.split('/').getOrNull(1) == route && e.second.isPinned(k) && earlier.none { it.isPinned(k) } }
    }
    peakMemo = Triple(each, pinnedNow, out)
    return out
}

/**
 * T421: the bytes in the online cache that only navigation's transient pins hold ([AheadPrefetch]'s stretch ahead, less what a
 * pinned record or a kept peak read holds too), so "Held for this trip" and the rows above it add up to [budgetBytes]. Null while
 * the cache's index is built (never waits for it); counted again only when the pins or the pinned bytes change. Any thread but
 * the UI one.
 */
fun Areas.tripBytes(): Long? {
    val pins = transientPins
    if (pins === AreaPins.NONE) return 0L
    val cache = OnlineService.get(app).cache
    if (!cache.ready) return null
    val pinnedNow = cache.pinnedBytes
    tripMemo?.takeIf { it.first === pins && it.second == pinnedNow }?.let { return it.third }
    val records = recordPins
    val peaks = peakPins
    val n = cache.bytesWhere(pinned = true) { k ->
        pins.isPinned(k) && !records.isPinned(k) && !(k.split('/').getOrNull(1) == io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.ROUTE && peaks.isPinned(k))
    }
    tripMemo = Triple(pins, pinnedNow, n)
    return n
}
// end T421

/**
 * T106 (ADR 0030's deferred item): the pinned tiles per source cache key ([TileCache.byPrefix] of the pinned entries:
 * key to tiles and bytes), with whether the phone reads that source now ([current]): after a server switch the old
 * source's pinned tiles stay on the phone, counted against the offline areas' budget, until their area is updated
 * (then they go) or unpinned. Biggest first. Pure, tested.
 */
internal fun pinnedBySource(byKey: Map<String, Pair<Int, Long>>, current: Collection<String>): List<Map<String, Any?>> =
    byKey.entries.sortedByDescending { it.value.second }.map { (key, v) ->
        linkedMapOf("source" to key, "tiles" to v.first, "bytes" to v.second, "inUse" to (key in current))
    }

/**
 * T106: the state an area takes when its failure is dismissed, from whether it is a pack, the share of its manifest's
 * tiles the map finds now ([share], null when unknown), the bytes it recorded and its [state]: `done` for a pack or a
 * whole corridor, `partial` for some tiles; null (remove it) when nothing of it was ever downloaded. An area whose tiles
 * the map does not find although it has bytes (fetched from another source, its Update refused) keeps them and its state.
 * Pure, tested.
 */
internal fun dismissedState(isPack: Boolean, share: Double?, bytes: Long, state: String): String? = when {
    isPack -> "done"
    share != null && share >= 1.0 -> "done"
    share != null && share > 0.0 -> "partial"
    bytes <= 0 -> null
    state == "done" || state == "partial" -> state
    else -> "partial"
}

/**
 * T140: the box an opaque record is pinned by ([area], its record-level bounds and zooms), its deepest zoom lowered
 * until the pin's cover (zooms 0 to the deepest, a tile of margin) fits half of [maxTiles]: the cover is filled in
 * memory at start-up, and a record of a kind this build does not know may span a country. Pure, tested.
 */
internal fun opaquePinArea(area: AreaOfInterest, maxTiles: Long): AreaOfInterest {
    var z = area.maxZoom
    while (z > area.minZoom && io.github.jasondorjeshort.dystopo.areas.AreaLimit.upperBound(area, 0..z, null, 1) > maxTiles / 2) z--
    return if (z == area.maxZoom) area else area.copy(maxZoom = z)
}

/**
 * T221: which cache keys removing an area deletes: a tile of its manifest ([byPrefix]: the key prefixes `<source>/<route>`
 * it may sit under, to the manifest's item) that no pinned area holds ([pinned]; the area itself has left the pins by
 * then). Pure, tested.
 */
internal fun removalMatcher(byPrefix: Map<String, TilesItem>, pinned: (String) -> Boolean): (String) -> Boolean = { k ->
    val t = parseTileKey(k)
    val item = t?.let { byPrefix[it.prefix] }
    item != null && t.ext == item.ext && item.tiles[t.z]?.contains(t.x, t.y) == true && !pinned(k)
}

/** T221: a removal in `GET /areas` and `GET /areas/{id}`: the record with `state` "removing" and the counter, as the row reads it. */
internal fun removalJson(x: Areas.Removal, now: Long = System.currentTimeMillis()): Map<String, Any?> = x.record.json() + mapOf(
    "state" to "removing", "removing" to linkedMapOf("done" to x.done, "total" to x.total, "line" to removingLine(x.done, x.total), "ms" to now - x.startedAt),
)

/**
 * T443b (T466's follow-up): [cover] with every z10-and-deeper tile set rounded out to whole 8 by 8 blocks of tiles (a vector cell; it holds
 * the DEM's 4 by 4 cells too), the shallower zooms as they are (a tile there is its own cell). Pure, tested. T572b: [s], the cells'
 * shift, for a route's own ([WantedBlocks.takes]).
 */
internal fun wholeCellCover(cover: Map<Int, TileSet>, s: Int = io.github.jasondorjeshort.dystopo.areas.Cells.VECTOR_SHIFT): Map<Int, TileSet> = cover.mapValues { (z, t) ->
    if (z < io.github.jasondorjeshort.dystopo.areas.Cells.MIN_CELL_ZOOM) t else TileSet(z).also { out ->
        t.forEachRow { y, x0, x1 ->
            val by = (y shr s) shl s
            for (yy in by until by + (1 shl s)) out.addRow(yy, (x0 shr s) shl s, (((x1 shr s) + 1) shl s) - 1)
        }
    }
}
