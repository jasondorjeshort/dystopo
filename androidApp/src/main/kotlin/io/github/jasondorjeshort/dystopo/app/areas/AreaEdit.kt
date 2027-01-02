package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.app.routing.RoutePieces
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRelease
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.DetailChange
import io.github.jasondorjeshort.dystopo.areas.EditRules
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.ReleaseAct
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RoadsRow

private val app: DystopoApp get() = DystopoApp.instance

// T575
/**
 * T575 (ADR 0089): the shape and the detail of an area on the phone are changed in the editor ([AreaPicker.startEdit]) and saved
 * ([reshape]). One act, as a Remove is: what the area alone wanted and wants no more is written down ([ReleaseLog]), the list is saved
 * with the area under its new id, and only then blocks go. What it lacks comes as any download does, by a tap that Save is.
 *
 * **Which area is meant** ([editedArea]): what the user did not touch stays as it was stored, zooms and all, so an edit undone is the
 * area itself. **What it is after** ([AreaEdit.record]): an area that lacks something is unfinished and counts by its blocks (T573b), so
 * routes and search go on over the old ground; one that lacks nothing is as finished as it was.
 *
 * **The two figures** ([EditCost]) are what the act does: "Downloads" what the loop's pass would bring ([Reconciler.cost]), "frees" what
 * the release deletes, file by file as [freeBlocks] judges it ([freedBytes]), with the loose tiles of an area not yet in blocks.
 */
internal class AreaEdit(val old: Areas.Record, val area: AreaOfInterest, private val lacking: () -> Boolean) {
    private val had = Blocks.wanted(listOf(AreaAsk.of(old.stored)), Blocks.ELEVATION_TOP)

    /** The blocks it asks for once it is saved. */
    val wants: BlockSet = Blocks.wanted(listOf(AreaAsk.of(area)), Blocks.ELEVATION_TOP)

    /**
     * It is the area that [old] is on the list for, by the rule for everybody who asks for ground ([recordFor]): [old] goes by its own id, which need
     * not be its area's (releases to v0.1.60).
     */
    private val isOwn: Boolean = recordFor(listOf(old), area) != null

    /** False: the area is as it was when the editor opened, whatever was tried in between. */
    val changed: Boolean = if (old.stored == old.area) !isOwn else area.id != old.stored.id

    /** The record's id once it is saved. */
    val id: String = if (isOwn) old.id else area.id

    /** Another detail of the same shape: what is said of it names no shape. */
    val detailOnly: Boolean = changed && area.shape == old.stored.shape

    /** It asks for something it did not ask for before. Only then Save fetches: one that only lets go needs no source and starts nothing. */
    val grows: Boolean = !wants.minus(had).isEmpty

    /** Something it asks for is not on the phone. */
    val lacks: Boolean by lazy(lacking)
    val fetches: Boolean get() = changed && grows && lacks

    /** Only added detail of an area that is whole: the detail it holds counts as whole until the rest is there ([Areas.Record.Raise]). */
    val raises: Boolean get() = fetches && old.isWhole && area.shape == old.stored.shape && had.minus(wants).isEmpty

    /** [now], the area on the list, as Save leaves it, before anything is fetched. [raise]: as added detail that waits ([raises]). Pure. */
    fun record(now: Areas.Record, name: String, raise: Boolean): Areas.Record {
        val n = now.copy(id = id, name = name, area = area.withName(name), cursor = null)
        fun done() = n.copy(state = "done", raise = null, error = null, autoResume = null, cancelled = false, heldInPart = false)
        return when {
            !grows && old.isWhole -> done()
            now.raise != null && zooms(area) == zooms(now.area) && !grows -> n.copy(state = if (now.state == "downloading") "partial" else now.state)
            !lacks -> done()
            !grows -> n.copy(state = if (now.state == "downloading") "partial" else now.state, raise = null, autoResume = now.autoResume?.copy(runFrom = null))
            raise -> done().copy(raise = Areas.Record.Raise.of(old.stored, deferred = true))
            else -> n.copy(state = "partial", raise = null, error = null, autoResume = null, cancelled = false, heldInPart = now.heldInPart || now.bytes > 0 && !now.blocksOnly)
        }
    }

    private fun zooms(a: AreaOfInterest) = Triple(a.minZoom, a.maxZoom, a.demMaxZoom)
}

/** T575: the area an edit begins from: what is held while added detail waits for a Start, what was asked for while it comes. */
internal val Areas.Record.stored: AreaOfInterest get() = if (raise?.deferred == true) heldArea else area

/** T575: what the editor edits of a shape: one outline, or a circle. */
internal sealed class EditForm {
    data class Ring(val points: List<AreaPoint>) : EditForm()
    data class Circle(val center: AreaPoint, val radiusM: Double) : EditForm()

    companion object {
        /** A box is its four corners; null: more than one outline, or a line. Pure. */
        fun of(shape: AreaShape): EditForm? = when (shape) {
            is AreaShape.Box -> Ring(listOf(AreaPoint(shape.south, shape.west), AreaPoint(shape.south, shape.east), AreaPoint(shape.north, shape.east), AreaPoint(shape.north, shape.west)))
            is AreaShape.Corridor -> shape.points.singleOrNull()?.let { Circle(it, shape.bufferM) }
            is AreaShape.Polygon -> shape.rings.singleOrNull()?.let(::Ring)
        }
    }
}

/** T575: [stored] once its form [was] is [now], at [detail] (null: not touched). What was not touched stays as it is stored. Pure, tested. */
internal fun editedArea(stored: AreaOfInterest, was: EditForm, now: EditForm, detail: AreaDetail?): AreaOfInterest {
    val shape = if (now == was) stored.shape else when (now) {
        is EditForm.Ring -> AreaShape.Polygon(AreaDraw.area(now.points).let { (it.shape as AreaShape.Polygon).rings }, (stored.shape as? AreaShape.Polygon)?.bufferM ?: 0.0)
        is EditForm.Circle -> AreaOfInterest.around(now.center, now.radiusM, AreaPicker.MIN_ZOOM, AreaPicker.FULL_MAX_ZOOM).shape
    }
    val a = stored.copy(shape = shape)
    return if (detail == null || detail == AreaDetail.of(stored)) a else a.at(detail)
}

/**
 * T575 (ADR 0031): why the shape of [r] cannot be edited, and what to do instead; null: it can. [trips]: trips alone ask for it; [roads]:
 * it is a country's roads row; [going]: it is being removed, or an earlier change of it still frees tiles; [file]: a file brought its
 * blocks, which are kept under its id (T585 lets them follow); [phone]: another phone did (T586), the same; [replacing]: it takes a file's place and is not whole yet ([replacesFile]). Pure, tested.
 */
internal fun editRefusal(r: Areas.Record, trips: Boolean, roads: Boolean, going: Boolean, file: Boolean, replacing: Boolean = false, phone: Boolean = false): String? = when {
    r.opaque != null -> NeedsNewerApp.USER_SENTENCE
    io.github.jasondorjeshort.dystopo.app.packs.FileAreas.isMount(r.pack) -> EDIT_FILE // T585
    r.pack != null || Areas.peakNames(r) -> EDIT_PACK
    going -> EDIT_GOING
    replacing -> EDIT_REPLACING
    roads -> EDIT_ROADS
    trips || (r.area.shape as? AreaShape.Corridor)?.points.orEmpty().size > 1 -> EDIT_TRIP
    EditRules.namedOf(r.area.shape) != null -> EDIT_COUNTRY
    EditForm.of(r.area.shape) == null -> EDIT_OUTLINES
    file -> EDIT_FILE
    phone -> EDIT_PHONE
    else -> null
}

/**
 * T585: the area [id] takes the place of one of [files] ("Update from ..."). The file's note names it by its id, which an edit would change: the file
 * would then come back in parts. The edit waits, as a note that followed would delete the file's ground outside a smaller shape. Pure, tested.
 */
internal fun replacesFile(id: String, files: List<io.github.jasondorjeshort.dystopo.app.packs.FileAreas.Area>): Boolean = files.any { it.updating == id }

internal const val EDIT_PACK = "This kind of map cannot be edited. Download an area here instead."
internal const val EDIT_GOING = "This area is being changed. Try again when it is done."
internal const val EDIT_REPLACING = "This area is still replacing a map from your file. Change it once the download is done."
internal const val EDIT_ROADS = "This row holds a country's roads and has no shape. Remove it, or download an area."
internal const val EDIT_TRIP = "This area follows a trip. Change the trip's route or its width instead."
internal const val EDIT_COUNTRY = "This area is a whole country or state. Remove it, or download a drawn area beside it."
internal const val EDIT_OUTLINES = "This area has more than one outline and cannot be edited here. Remove it, or download a new one."
internal const val EDIT_PHONE = "This area came from another phone, and its shape cannot be changed yet. Download an area here instead."
internal const val EDIT_FILE = "This area's map came as a file, and its shape cannot be changed yet. Download an area here instead."
internal const val EDIT_GONE = "This area is no longer on this phone."

/** The reason on a row whose new shape is saved and whose download did not start; the row offers Continue ([OfflineMapList.saysCap]). [startRefused] makes them. */
internal const val EDIT_SAVED = "The new shape is saved."
internal const val EDIT_NO_SOURCE = "$EDIT_SAVED Nothing can be downloaded without a map source: choose one in Settings › Sources, then tap Continue."

/** The same of another detail alone. */
internal const val EDIT_DETAIL_SAVED = "The new detail is saved."

/**
 * T575: what the row says when the download that Save asks for was refused with [why]: first what is saved all the same ([saved], [EDIT_SAVED] or
 * [EDIT_DETAIL_SAVED]; null: nothing was), then the reason. [raise]: the row offers Start and not Continue. Pure, tested.
 */
internal fun startRefused(why: String?, saved: String?, raise: Boolean): String {
    val reason = if (why != AreaDownload.NO_SOURCE) why else
        "Nothing can be downloaded without a map source: choose one in Settings › Sources, then tap ${if (raise) OfflineMapList.START else OfflineMapList.CONTINUE}."
    return listOfNotNull(saved, reason).joinToString(" ")
}

internal const val EDIT_NOTHING = "Nothing is changed."
internal const val EDIT_KEEPS = "Nothing to download, nothing to free"
internal const val EDIT_SIZES = "Working out the sizes"
internal const val EDIT_WAITS = "What is added waits until a map source is set."
internal const val SAVE = "Save"

/** T575: what Save does: [downloads] as the loop's pass would bring it (null: it starts none), [frees] the bytes that leave the phone, [gone] what the area lets go. */
class EditCost(val downloads: AreaFetch?, val frees: Long, val gone: BlockSet? = null) {
    /** T619: "Includes 348 tiles that replace older ones on this phone."; null: all that comes is new. The source may have newer data of ground that is held. */
    val renewsLine: String? get() = downloads?.renews?.takeIf { it > 0 }?.let { "Includes ${String.format(java.util.Locale.US, "%,d", it)} ${if (it == 1L) "tile that replaces an older one" else "tiles that replace older ones"} on this phone." }

    /** "Downloads 40 MB, frees 12 MB"; a half that is nothing is left out. */
    val line: String get() {
        val down = downloads?.takeIf { it.tiles > 0 }?.let { "ownloads ${aboutSize(it.bytes)}" }
        val free = frees.takeIf { it > 0 }?.let { "rees ${aboutSize(it)}" }
        return when {
            down != null && free != null -> "D$down, f$free"
            down != null -> "D$down"
            free != null -> "F$free"
            else -> EDIT_KEEPS
        }
    }
}

/** T575: the list [all] with [n] in the place of the area [id]. */
internal fun afterEdit(all: List<Areas.Record>, id: String, n: Areas.Record): List<Areas.Record> = all.map { if (it.id == id) n else it }

/**
 * T575: the bytes that go when [gone] is released and the list is [after]: of each file what [freeBlocks] deletes of it, by the same plan
 * ([Reconciler]'s). Looks into the files to be cut: not for a thread that draws.
 */
internal fun freedBytes(store: BlockStore, gone: BlockSet, after: List<Areas.Record>): Long {
    if (gone.isEmpty) return 0L
    val act = releaseActs(gone, after)
    return store.all().filter { isFreed(it, null) && gone.shallowest(it.key) != null }.sumOf { h ->
        when (val does = act(h)) {
            ReleaseAct.Keep -> 0L
            ReleaseAct.Delete -> h.bytes
            is ReleaseAct.Cut -> cutBytes(store, h, does.depth) // T576
        }
    }
}

/** T576: what [freeBlocks] does with each file of a block when [gone] is released and the list is [after]. */
internal fun releaseActs(gone: BlockSet, after: List<Areas.Record>): (BlockStore.Held) -> ReleaseAct {
    val asks = after.associate { it.id to keptAsk(it) }
    val plan = BlockPlan(
        Blocks.wanted(asks.values.filterNotNull(), 0, 0), 0L, System.currentTimeMillis(), copies = { emptyList() }, offer = { null },
        ownWanted = { id -> if (id in asks) Blocks.wanted(listOfNotNull(asks[id]), Blocks.ELEVATION_TOP) else null },
    )
    val release = BlockRelease(0L, gone)
    return { h -> plan.act(release, h.key, h.copy) }
}

/** T575: why an area that holds [r]'s bytes, frees and downloads as [c] says does not fit; null: it does, or it only gets smaller. */
internal fun editBudget(r: Areas.Record, c: EditCost, inUse: Long, budgetMb: Long): String? = c.downloads?.takeIf { it.tiles > 0 && it.bytes > c.frees }?.let { d ->
    areaBudgetError(inUse, r.bytes - minOf(c.frees, r.bytes) + d.bytes, if (r.pinned) r.bytes else 0L, budgetMb)
}

/** The squares of the map that [keys] cover, side by side ones as one: zoom, row, first and last column. The blocks, or an area too shallow for them its deepest tiles. Pure. */
internal fun heldRows(keys: Collection<BlockKey>): List<IntArray> {
    val map = keys.filter { it.layer == BlockLayer.MAP }
    val z = map.maxOfOrNull { it.z } ?: return emptyList()
    val out = ArrayList<IntArray>()
    for ((y, row) in map.filter { it.z == z }.groupBy({ it.y }, { it.x }).toSortedMap()) for (x in row.distinct().sorted()) {
        val last = out.lastOrNull()
        if (last != null && last[1] == y && last[3] == x - 1) last[3] = x else out += intArrayOf(z, y, x, x)
    }
    return out
}

/** T575: why [r] cannot be edited now ([io.github.jasondorjeshort.dystopo.app.areas.editRefusal]); null: it can. */
internal fun Areas.editRefusal(r: Areas.Record): String? = editRefusal(
    r, trips = isTrips(r), roads = RoadsRow.countryOf(r.id, r.area, r.name) != null, going = isChanging(r.id),
    file = brought(r.id, BlockOrigin.FILE), phone = brought(r.id, BlockOrigin.PEER), replacing = isReplacing(r.id),
)

private fun brought(id: String, by: BlockOrigin) = OnlineService.get(app).blocks.all().any { it.meta.owner == id && it.meta.origin == by }
private fun isReplacing(id: String): Boolean = replacesFile(id, io.github.jasondorjeshort.dystopo.app.packs.MapFiles.files.all())

/** T575: the area [id] is being removed or changed, be it still under its old id. */
private fun Areas.isChanging(id: String): Boolean = removals.any { it.record.id == id } || lowerings.any { it.isOf(id) }

/** T575: another area on the phone is what [e] would make of its own; the refusal of [rekeyedList], before anything is counted. */
private fun Areas.isTaken(e: AreaEdit): Boolean = isTaken(all(), e)

/** Pure, tested. */
internal fun isTaken(all: List<Areas.Record>, e: AreaEdit): Boolean = e.id != e.old.id && isTaken(all, e.old.id, e.area)

/** T575: the edit of [r] to [area]. */
internal fun Areas.editOf(r: Areas.Record, area: AreaOfInterest): AreaEdit = AreaEdit(r, area) { AreaLoop.lacks(AreaAsk.of(area)) }

/** The loose tiles of [r] that the edit [e] leaves to nobody; [self]: the id the area has when it is asked. An area in blocks alone has none: what lies loose there came with a view. */
private fun Areas.looseGone(r: Areas.Record, e: AreaEdit, self: String): ((String) -> Boolean)? {
    if (r.blocksOnly) return null
    val was = (manifest(r.id) ?: manifestOf(r) ?: return null).items.filterIsInstance<TilesItem>()
    val stays = (manifestOf(r.copy(area = e.area)) ?: return null).items.filterIsInstance<TilesItem>()
    return looseGone(byPrefixOf(was, r), byPrefixOf(stays, r), e.wants) { k -> pinnedByOthers(self).isPinned(k) }
}

/**
 * T575: which loose tiles an edit lets go of: those that the area had ([was], [removalMatcher]'s input), but for what it still has ([stays]), what lies in the
 * blocks it [wants] now, and what others hold ([pinned]). Pure, tested.
 */
internal fun looseGone(was: Map<String, TilesItem>, stays: Map<String, TilesItem>, wants: BlockSet, pinned: (String) -> Boolean): (String) -> Boolean {
    val left = removalMatcher(stays) { false }
    fun wanted(k: String): Boolean {
        val t = parseTileKey(k) ?: return false
        val layer = BlockLayer.entries.firstOrNull { it.route == was[t.prefix]?.route } ?: return false
        return BlockKey.of(layer, t.z, t.x, t.y)?.let { wants.depth(it) }?.let { it >= t.z } == true
    }
    return removalMatcher(was) { k -> left(k) || wanted(k) || pinned(k) }
}

/** T575: what saving [e] does. Waits for the count of the tiles on the phone, and looks at every block: not for a thread that draws. */
internal fun Areas.editCost(e: AreaEdit): EditCost {
    if (!e.changed) return EditCost(null, 0L)
    val cache = OnlineService.get(app).cache
    if (e.fetches || !e.old.blocksOnly) cache.awaitReady("an edit of an area")
    val ask = AreaAsk.of(e.area)
    val downloads = if (e.fetches && OnlineService.get(app).fetcher != null) areaFetch(AreaLoop.asked(ask), AreaLoop.cost(ask, instead = e.old.id, update = false)) else null
    val before = all()
    val after = afterEdit(before, e.old.id, e.record(e.old, e.old.name, raise = false))
    val gone = releaseList.letsGo(before, after, e.old.id, ReleaseLog.Kind.SHAPE)
    // The new area is on neither list for the pins, so what it keeps is asked of its own tiles ([looseGone]).
    return EditCost(downloads, freedBytes(OnlineService.get(app).blocks, gone, after) + (looseGone(e.old, e, e.old.id)?.let { cache.bytesWhere(pinned = null, matches = it) } ?: 0L), gone)
}

/** T575: what the public map source allows of added detail in one download, which cannot come in parts ([LoopTaps]). */
private fun Areas.raisesInOneTap(e: AreaEdit): Boolean =
    OnlineService.get(app).fetcher?.server != DirectSources.SERVER || !AreaLimit.overDirectCap(AreaLoop.cost(AreaAsk.of(e.area), instead = e.old.id, update = false).mapTiles)

/**
 * T575: the area [id] becomes [area] with the name [name]. The list is saved first; thrown out of here with [NOTHING_CHANGED] nothing is
 * different. A download that cannot start is said on the row ([EDIT_SAVED]) and is no failure of the edit. [chunkDelayMs] slows the
 * deletes for a frame; [onSaved]: the list is saved, and what is left to do takes a while. Not on the UI thread, nor with a lock held.
 */
internal fun Areas.reshape(id: String, area: AreaOfInterest, name: String, chunkDelayMs: Long = 0, onSaved: () -> Unit = {}): Map<String, Any?> =
    AreaLoop.beforeTap(area.id) { reshaped(id, area, name, chunkDelayMs, onSaved) } // T625: what is lacking comes by the tap at the end, not by itself before it

private fun Areas.reshaped(id: String, area: AreaOfInterest, name: String, chunkDelayMs: Long, onSaved: () -> Unit): Map<String, Any?> {
    val t0 = System.currentTimeMillis()
    val r = get(id)?.takeIf { it.id == id } ?: throw NoSuchElementException(EDIT_GONE)
    editRefusal(r)?.let { throw IllegalStateException(it) }
    val label = name.trim().ifEmpty { r.name }
    val e = editOf(r, area)
    if (!e.changed) {
        val renamed = label != r.name
        return linkedMapOf("id" to r.id, "fromId" to r.id, "unchanged" to !renamed, "name" to if (renamed) rename(r.id, label).name else r.name)
    }
    if (e.id == r.id) { // the detail that waits for its Start is chosen here
        if (label != r.name) rename(r.id, label)
        return linkedMapOf<String, Any?>("id" to r.id, "fromId" to r.id, "unchanged" to false) + begin(get(r.id) ?: throw NoSuchElementException(EDIT_GONE), r.contours, saved = null)
    }
    check(!isTaken(e)) { DETAIL_TAKEN }
    // From here on it is this edit's: the count takes seconds, and neither a second Save nor a change of detail may begin meanwhile.
    synchronized(this) {
        check(!isChanging(r.id) && !isChanging(e.id)) { EDIT_GOING }
        lowerings = lowerings + Areas.Lowering(e.id, label, t0, from = r.id, detailOnly = e.detailOnly)
    }
    val cost: EditCost
    val raise: Boolean
    var letGo: ReleaseLog.Entry? = null
    val after: Areas.Record
    var deleted = 0
    try {
        cost = editCost(e)
        raise = e.raises && raisesInOneTap(e)
        val cache = OnlineService.get(app).cache
        val loose = looseGone(r, e, e.id)
        val ground = RoutePieces.groundOf(r.id) // while the old id is on the list
        val (n, entry) = rekey(r, area, AreaDownload.localManifest(area.withName(label), r.source), null, ReleaseLog.Kind.SHAPE) { now ->
            check(!isReplacing(r.id)) { EDIT_REPLACING } // T585: an "Update from ..." may have come while the cost was counted
            e.record(now, label, raise)
        }
        letGo = entry
        RoutePieces.changing(ground) // the routes over what goes, as at a Remove: saved, and before a tile goes
        onSaved()
        AreaLoop.removed(r.id) // a pass over the old shape ends; its tap went along
        fun counting(done: Int, total: Int) {
            synchronized(this) { lowerings = lowerings.map { if (it.id == n.id) it.copy(done = done, total = total) else it } }
            if (chunkDelayMs > 0 && total > 0) Thread.sleep(chunkDelayMs)
        }
        val blocks = if (entry == null) 0 else AreaLoop.free(entry, ::counting)
        deleted = blocks + if (loose == null) 0 else cache.clearWhere(onChunk = { done, total -> counting(blocks + done, blocks + total) }, matches = loose)
        if (loose != null) dropUnheld()
        val m = manifest(n.id)
        val counted = countBytes(n)
        val bytes = counted ?: (n.bytes - cost.frees).coerceAtLeast(0L)
        val planned = plannedBytes(n, bytes) // T615
        after = update(n.id) { it.copy(bytes = bytes, tiles = m?.tileCount ?: it.tiles, estimateBytes = planned) } ?: n
    } finally {
        letGo?.let(AreaLoop::giveBack)
        synchronized(this) { lowerings = lowerings.filter { it.id != e.id } }
    }
    val there = get(after.id)?.id == after.id // a Remove may have come while the tiles went: then nothing of it is begun again
    if (raise && there) AreaDetail.of(area)?.let { saveRaiseManifest(DetailChange.raiseManifest(AreaDownload.changeOf(after, it, OnlineService.get(app).fetcher?.server ?: r.source))) }
    Log.i(Areas.TAG, "area ${after.name}: a new shape, ${cost.line}")
    val begun: Map<String, Any?> = when {
        !there -> linkedMapOf("started" to false, "why" to EDIT_GONE)
        e.fetches -> begin(after, r.contours, if (e.detailOnly) EDIT_DETAIL_SAVED else EDIT_SAVED)
        else -> { AreaLoop.wake("an edit"); emptyMap<String, Any?>() }
    }
    // The roads for long routes lie over the z7 tiles that are held; a download that brings some makes them anew at its end ([AreaLoop]).
    fun roads(a: AreaOfInterest) = a.osmZooms()?.contains(RoadsLayer.ZOOM) == true
    if ((roads(r.heldArea) || roads(area)) && !(begun["started"] == true && roads(area))) {
        runCatching { AreaRouting.Roads.changed(app) }.onFailure { Log.w(Areas.TAG, "the roads graph's trigger failed", it) }
    }
    return linkedMapOf<String, Any?>(
        "id" to after.id, "fromId" to r.id, "unchanged" to false, "name" to after.name, "line" to cost.line, "downloadBytes" to (cost.downloads?.bytes ?: 0L), "freedBytes" to cost.frees,
        "tilesDeleted" to deleted, "bytesBefore" to r.bytes, "bytes" to after.bytes, "ms" to System.currentTimeMillis() - t0,
    ) + begun
}

/** T575: the editor's count of one shape: [area] in the place of the one on the list, what that does ([cost]), and why it may not ([refusal]). */
class EditCount(
    val area: AreaOfInterest, val changed: Boolean, val cost: EditCost, val refusal: String?,
    /** Something is to come, and no source is set: Save keeps the shape and the row waits. */
    val waits: Boolean = false,
    /** How many taps the public map source takes for it ([tapsCardLine]). */
    val tapsLine: String? = null,
    /** The squares of the map that the area holds and keeps ([heldRows]). */
    val held: List<IntArray> = emptyList(),
    /** The area's id once it is saved. */
    val id: String = area.id,
) {
    /** The live line; [named]: only the name is another. */
    fun line(named: Boolean): String = if (!changed && !named) EDIT_NOTHING else cost.line

    fun json(): Map<String, Any?> = linkedMapOf(
        "id" to id, "changed" to changed, "downloadBytes" to (cost.downloads?.bytes ?: 0L), "downloadTiles" to (cost.downloads?.tiles ?: 0L), "freesBytes" to cost.frees,
        "downloadMapTiles" to (cost.downloads?.vectorTiles ?: 0L), "renewsTiles" to (cost.downloads?.renews ?: 0L), "renewsLine" to cost.renewsLine,
        "waits" to waits, "heldRows" to held.size, "heldSquares" to held.sumOf { it[3] - it[2] + 1 },
    )
}

/** T575: [EditCount] of the area [id] as [area]. As [editCost], not for a thread that draws. */
internal fun Areas.editCount(id: String, area: AreaOfInterest): EditCount {
    val r = get(id)?.takeIf { it.id == id } ?: throw NoSuchElementException(EDIT_GONE)
    val e = editOf(r, area)
    val c = editCost(e)
    val fetcher = OnlineService.get(app).fetcher
    val down = c.downloads
    val public = fetcher?.server == DirectSources.SERVER
    val refusal = when {
        e.changed && isTaken(e) -> DETAIL_TAKEN
        public && down != null && RoadsLayer.roadsOnly(area) -> capRefusalLine(down.vectorTiles, lessDetailHelps(area))
        else -> null
    } ?: editBudget(r, c, budgetBytes(), AppSettings.pinnedCacheMb)
    val held = AreaLoop.blocksOf(r.id).filter { it.state == BlockState.MET && c.gone?.shallowest(it.key) != it.key.z }.map { it.key }
    return EditCount(area, e.changed, c, refusal, e.fetches && down == null, down?.takeIf { public }?.let { tapsCardLine(it.vectorTiles, it.vectorBytes) }, heldRows(held), e.id)
}

/** The tap that Save is: of the new ground alone, and not of tiles here that are only old by age (T625). What refuses it stands on the row, which offers Continue (or Start); the edit is saved all the same, and [saved] says so. */
private fun begin(r: Areas.Record, contours: Boolean, saved: String?): Map<String, Any?> = try {
    linkedMapOf("started" to true, "start" to AreaLoop.start(r.area, r.name, null, contours, Asks.By.USER, of = r.id, update = false))
} catch (x: IllegalStateException) {
    val why = startRefused(x.message, saved, raise = r.raise != null)
    Areas.update(r.id) { it.copy(error = why, autoResume = (it.autoResume ?: AutoResume()).let { a -> a.copy(stopped = a.stopped ?: AutoResume.STOP_CAP) }) }
    linkedMapOf("started" to false, "why" to why)
}
// end T575
