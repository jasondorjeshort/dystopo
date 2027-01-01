package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Country
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RoadsRow
import java.util.concurrent.ConcurrentHashMap

/**
 * T434 (ADR 0073, "Its data, the roads rows"; ADR 0075, "Every holding listed"): the "Roads for long routes" rows, one per country,
 * the z7 major-roads tiles layer B is built from ([RoadsLayer]).
 *
 * - **A row is an area record** of the country's polygon at z7 alone ([RoadsLayer.roadsArea], named by the country), downloaded by
 *   [AreaDownload] as any area is: the public source's limit (a country past 3,000 tiles or 50 MB takes several taps), the budget, the
 *   notification, Remove. Its tiles carry no elevation and no margin
 *   ([AreaDownload.localManifest]). It is listed under "Downloaded by the app" ([OfflineMapList.roadsRow]) and is never a map for
 *   search or layer A ([io.github.jasondorjeshort.dystopo.app.search.AreaTiles.areas] leaves it out). [isRoadsRow] tells one by its
 *   id, which is the country polygon's own: one row per country, shared by every area in it.
 * - **A new area's tap** ([AreaDownload.start] of a new area by the user) brings the rows of the countries
 *   its shape touches ([afterAreaStart], [RoadsLayer.countriesTouching]) that the phone lacks: each recorded and queued behind the
 *   area's download, so the same tap starts them (as much of each as one tap allows; its row then offers Continue).
 * - **An area held from before** whose countries have no row offers each as [offers] ([OfflineMapList.ROADS_GET]: "Get (about 28
 *   MB)"), fetched only on that tap ([get]); the route card's offer (T448) reads the same list from `GET /route/status` `roads`.
 *
 * Nothing here runs at a start without a screen: the offers are read by the Offline maps list's poll and the debug routes, the
 * downloads run under the download's notification (ADR 0071).
 */
object RoadsRows {
    private const val TAG = Areas.TAG

    /** Record id to its country's code, "" for a record that is no roads row (memo: the id is the polygon's hash). */
    private val countryById = ConcurrentHashMap<String, String>()

    /** Area id to the codes of the countries its shape touches (memo). */
    private val touchedById = ConcurrentHashMap<String, List<String>>()

    /** Country code to its row's (tiles, estimated bytes) (memo). */
    private val sizeByCode = ConcurrentHashMap<String, Pair<Int, Long>>()

    /** [r]'s country when it is a roads row (a polygon at z7 alone whose id is its named country's row, [RoadsRow]), else null. */
    fun countryOf(r: Areas.Record): Country? {
        if (r.pack != null || r.opaque != null || r.area.shape !is AreaShape.Polygon || !RoadsLayer.roadsOnly(r.area)) return null
        val code = countryById.getOrPut(r.id) { RoadsRow.countryOf(r.id, r.area, r.name)?.code ?: "" } // T444h: the rule is shared's
        return code.takeIf { it.isNotEmpty() }?.let { Countries.byCode(it) }
    }

    /** Records list to the z7 covers of its roads rows (memo, built again when [Areas.list] changes). */
    @Volatile private var coverMemo: Pair<List<Areas.Record>, List<io.github.jasondorjeshort.dystopo.areas.TileSet>>? = null

    /**
     * Whether z/x/y is a z7 tile inside a roads row on the phone: routing data, so the map's holdings, its chip and its source
     * naming do not count it as the tile cache's ([io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.cacheHolding]).
     */
    fun covers(z: Int, x: Int, y: Int): Boolean {
        if (z != RoadsLayer.ZOOM) return false
        val all = runCatching { Areas.list }.getOrDefault(emptyList())
        val sets = coverMemo?.takeIf { it.first === all }?.second
            ?: all.filter { routingOnly(it) }.map { r -> io.github.jasondorjeshort.dystopo.areas.TileCover.of(r.area, RoadsLayer.ZOOM) }.also { coverMemo = all to it } // T449: and "Main roads only" areas
        return sets.any { it.contains(x, y) }
    }

    /** Whether [r] is a roads row. */
    fun isRoadsRow(r: Areas.Record): Boolean = countryOf(r) != null

    /**
     * T449 (ADR 0075): whether [r] holds routing data alone: a roads row or a "Main roads only" area (the user's shape at z7 alone,
     * [io.github.jasondorjeshort.dystopo.areas.AreaDetail.ROADS]). Such a record feeds B and is left out of the map's holdings, the
     * lookup, search and layer A, as T434 left the rows out; only the lists (Your areas, Downloaded by the app) tell the two apart.
     */
    fun routingOnly(r: Areas.Record): Boolean = r.pack == null && r.opaque == null && RoadsLayer.roadsOnly(r.area)

    /** The codes of the countries [area]'s shape touches ([RoadsLayer.countriesTouching]; memo by its id). */
    fun countriesOf(area: AreaOfInterest): List<String> = touchedById.getOrPut(area.id) {
        RoadsLayer.countriesTouching(area, Countries.all).map { it.code }
    }

    /** Country [code]'s row: its tiles and estimated bytes ([RoadsLayer.estimate]); null when no area holds the country. */
    fun sizeOf(code: String): Pair<Int, Long>? = sizeByCode[code] ?: Countries.byCode(code)?.let { RoadsLayer.roadsArea(it) }?.let { RoadsLayer.estimate(it) }?.also { sizeByCode[code] = it }

    /**
     * The areas the offers come from: the user's areas kept as tiles (whole or in part, [Areas.holds]), not a roads row, not a sky view's read, not
     * at z7 alone (a "Main roads only" area holds its own roads), and not one whose [first] download is at work.
     */
    fun holders(records: List<Areas.Record>, first: (Areas.Record) -> Boolean = Areas::firstUnderWay): List<Areas.Record> = records.filter { r ->
        r.pack == null && r.opaque == null && r.area.shape !is AreaShape.Box && !RoadsLayer.roadsOnly(r.area) &&
            !Areas.peakNames(r) && (Areas.keptWhole(r) || Areas.holds(r) && !first(r))
    }

    /**
     * Whether the main roads that [r] holds make long routes: [Areas.keptWhole], or, T575, what is here of an unfinished area ([Areas.holds], also of one the user stopped)
     * that is no country's roads row: a "Main roads only" area that was made larger keeps its routes until the rest has
     * come; not a sky view's read; at z7 among its held zooms, so the roads rows and the areas at z7 alone.
     */
    fun feeds(r: Areas.Record): Boolean =
        r.pack == null && r.opaque == null && !Areas.peakNames(r) && (Areas.keptWhole(r) || Areas.holds(r) && (r.heldInPart || countryOf(r) == null)) &&
            r.heldArea.osmZooms()?.contains(RoadsLayer.ZOOM) == true

    /** The roads rows among [records], with their countries. */
    fun rows(records: List<Areas.Record>): List<Pair<Areas.Record, Country>> = records.mapNotNull { r -> countryOf(r)?.let { r to it } }

    /**
     * The rows a Get would fetch: each country an area of [records] ([holders]) touches that has no roads row on the phone (in any
     * state: a row stopped or waiting has its own Retry and part buttons), in the order the areas list them.
     */
    fun offers(records: List<Areas.Record>): List<RoadsLayer.Offer> {
        val have = rows(records).map { it.second.code }.toSet()
        val want = LinkedHashSet<String>()
        for (r in holders(records)) for (code in runCatching { countriesOf(r.area) }.getOrDefault(emptyList())) if (code !in have) want += code
        return want.mapNotNull { code ->
            val c = Countries.byCode(code) ?: return@mapNotNull null
            val (tiles, bytes) = sizeOf(code) ?: return@mapNotNull null
            RoadsLayer.Offer(code, c.name, tiles, bytes)
        }
    }

    /**
     * The user's tap that fetches country [code]'s row (Offline maps' Get, the route card's, a new area's tap through
     * [afterAreaStart]): recorded as waiting and started now, or queued behind the area download running ([AreaDownload.startOrQueue]).
     * A row already on the phone is started again as its own row's Retry would. Over the public source's cap a tap brings what the cap allows.
     * [with]: it comes with the tap on that new area and spends what the area leaves of its grant (T573b); what does not fit goes on with the
     * next tap on the area, or on the row.
     */
    fun get(code: String, with: String? = null): Map<String, Any?> {
        val c = Countries.byCode(code) ?: throw NoSuchElementException("no country '$code'")
        val area = RoadsLayer.roadsArea(c) ?: throw IllegalArgumentException("no area can hold ${c.name}")
        val fetcher = OnlineService.get(io.github.jasondorjeshort.dystopo.app.DystopoApp.instance).fetcher ?: throw IllegalStateException(AreaDownload.NO_SOURCE)
        val old = synchronized(Areas.loopBook.lock) { // T576: a row that another tap put there meanwhile is not written over as new
            Areas.of(area).also { if (it == null) Areas.put(Areas.Record(id = area.id, name = c.name, area = area, createdAt = System.currentTimeMillis(), pinned = true, state = "pending", source = fetcher.server, madeInBlocks = true)) }
        }
        if (old == null) countryById[area.id] = c.code
        val r = Areas.of(area) ?: throw IllegalStateException("the roads row of ${c.name} was not recorded")
        Log.i(TAG, "roads for long routes, ${c.name}: ${if (old == null) "new" else "again"} (${sizeOf(code)?.first} tiles)")
        return linkedMapOf("country" to c.code, "id" to r.id) + AreaDownload.startOrQueue(r, byApp = with != null, with = with)
    }

    /**
     * After the download of a new area, [id] on the list, was started by the user's tap: the rows of the countries [area] touches that the phone lacks, each
     * fetched by [get] (queued behind the area). On a thread of its own (the countries are measured against the area's shape). Not for
     * a roads row itself, nor an area at z7 alone. A row that another area's tap brought and that is not finished comes with this one too. Once [area] is
     * cancelled or removed it brings nothing more.
     */
    fun afterAreaStart(area: AreaOfInterest, id: String) {
        if (RoadsLayer.roadsOnly(area) || area.shape is AreaShape.Box) return
        Thread({
            try {
                val have = rows(Areas.all()).associate { (r, c) -> c.code to r }
                val queued = ArrayList<String>()
                fun over() = Areas.get(id)?.cancelled != false
                for (code in countriesOf(area)) {
                    if (over()) break
                    val row = have[code]
                    if (row != null) {
                        if (!row.isWhole && AreaLoop.joins(row.id, id)) queued += code
                        continue
                    }
                    runCatching { get(code, with = id) }.onSuccess { queued += code }.onFailure { Log.w(TAG, "roads for long routes, $code: not started: ${it.message}") }
                }
                if (over()) AreaLoop.endBrought(id)
                last = linkedMapOf("area" to id, "countries" to countriesOf(area), "held" to have.keys.toList(), "started" to queued, "at" to System.currentTimeMillis())
            } catch (e: Exception) {
                Log.w(TAG, "roads for long routes after ${area.name} failed", e)
            }
        }, "dystopo-roads-rows").apply { isDaemon = true }.start()
    }

    /**
     * After [removed] (an area, not a row) left the phone: each unfinished roads row that came with an area (T573c: a part of it
     * saved or not, waiting, running, stopped or cancelled) and whose country no area left touches is removed too, its download
     * stopped and its place in the queue dropped: nothing asks for it now. A row on the phone whole stays until its own Remove
     * (ADR 0073: removable and shared), and so does one asked for by itself, by Get or by a tap on the row; one of which it is not
     * known counts as such. Returns the ids removed (`GET /areas/roads` `lastRemoved`).
     */
    fun afterAreaRemoved(removed: Areas.Record): List<String> {
        if (isRoadsRow(removed) || RoadsLayer.roadsOnly(removed.area)) return emptyList()
        return takeAway(leftBehind(Areas.all(), AreaLoop::cameWithAnArea), removed.id)
    }

    /** Removes the rows [gone], which went with the area [after]; null: with one that is known no more. */
    private fun takeAway(gone: List<String>, after: String?): List<String> {
        if (gone.isEmpty()) return emptyList()
        for (id in gone) {
            AreaDownload.unqueue(id)
            runCatching { Areas.remove(id) }.onFailure { Log.w(TAG, "roads for long routes: removing $id failed", it) }
        }
        lastRemoved = linkedMapOf("after" to after, "removed" to gone, "at" to System.currentTimeMillis())
        return gone
    }

    /** The roads rows of [all] that go with the last area of their country ([afterAreaRemoved]); [came]: whether the row came with an area. */
    internal fun leftBehind(all: List<Areas.Record>, came: (id: String) -> Boolean): List<String> {
        val unfinished = rows(all).filter { (r, _) -> !Areas.keptWhole(r) && came(r.id) }
        if (unfinished.isEmpty()) return emptyList()
        val wanted = all.filter { r -> r.pack == null && r.opaque == null && countryOf(r) == null && !RoadsLayer.roadsOnly(r.area) && r.area.shape !is AreaShape.Box && !Areas.peakNames(r) }
            .flatMap { runCatching { countriesOf(it.area) }.getOrDefault(emptyList()) }.toSet()
        return unfinished.filter { (_, c) -> c.code !in wanted }.map { it.first.id }
    }

    /** What a Remove that a kill cut short leaves of its rows, for a start to finish; nothing while an area may be there that is not known. */
    internal fun leftOver(list: ListState, came: (id: String) -> Boolean): List<String> = if (list.mayRelease) leftBehind(list.known.orEmpty(), came) else emptyList()

    /** T573c: at a start or an opening, before the loop looks for work: takes what a Remove that a kill cut short left ([leftOver]). */
    fun finish() = takeAway(leftOver(Areas.listState(), AreaLoop::cameWithAnArea), after = null)

    /** The last [afterAreaRemoved] that removed a row. */
    @Volatile var lastRemoved: Map<String, Any?>? = null
        private set

    /** The last [afterAreaStart]: the area, the countries it touches, those already held, those started (`GET /areas/roads`). */
    @Volatile var last: Map<String, Any?>? = null
        private set

    /** `GET /areas/roads`: the rows held, the offers, the last area's countries. */
    fun json(records: List<Areas.Record> = Areas.all()): Map<String, Any?> = linkedMapOf(
        "rows" to rows(records).map { (r, c) ->
            linkedMapOf("country" to c.code, "name" to c.name, "id" to r.id, "state" to r.state, "bytes" to r.bytes, "tiles" to r.tiles, "error" to r.error)
        },
        "offers" to offers(records).map { it.json() },
        "holders" to holders(records).map { r -> linkedMapOf("id" to r.id, "name" to r.name, "countries" to runCatching { countriesOf(r.area) }.getOrNull()) },
        "lastAreaStart" to last,
        "lastRemoved" to lastRemoved,
    )
}
