package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks
import io.github.jasondorjeshort.dystopo.app.packs.DownloadStatus
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.areas.TripCorridor
import io.github.jasondorjeshort.dystopo.packs.CatalogStatus
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.util.Locale
import kotlin.math.floor

/**
 * T234 (ADR 0056, proposal 0056's B1a and its L1 section): the one list of offline maps. Pure: [rows] joins the packs on the
 * phone with the area records, the downloads under way and the removals, so a map shows once however it arrived (imported,
 * from the server's catalog, from a link, from a nearby phone, a region download, a drawn area or a trip's corridor). It
 * reads nothing itself: the Areas sheet's poll and `GET /areas/rows` gather the [Inputs] ([offlineMapInputs]).
 *
 * **The join**, one row per pack name and one per record without a pack:
 * - `pack:P` for every name P that a pack on the phone, a record, a download, the region job or a removal names; named by
 *   the newest record naming P, else P. Its state comes from the removal, then the download, then the pack itself.
 * - T585: `area:<id>` too for the area of an opened file, whose `pack` is a name of its own ([FileAreas.isMount]).
 * - `area:<id>` for a record with no pack (a drawn area, a disc, a corridor, a trip's), and for every unreadable record
 *   ([Areas.Record.opaque]), whatever it names.
 *
 * **One state word per row**, by the first of the proposal's table that holds ([PACK_WORDS] and [AREA_WORDS] in that order):
 * Removing, Needs a newer app, Downloading / Updating / Building / Fetching the trail network, Paused, Waiting / Update queued,
 * Download stopped, Not on this phone, Part saved, Incomplete, Update available, Saved, May be cleared.
 *
 * **An update** (T406, the owner's words of 2026-11-30): while a map on the phone downloads again (Update, Download again) its
 * row reads [UPDATING] with its percent, [UPDATE_QUEUED] while it waits behind another download (a pack's job queued, an area
 * in [AreaDownload.queued]), then [SAVED] (or [MAY_BE_CLEARED]) when done, or [UPDATE_AVAILABLE] again when it is stopped:
 * the row's Remove then only stops it ([REMOVE_STOPS_ONLY]), and a second Remove removes the map.
 *
 * T413: an area behind only in its elevation ([Inputs.elevationBehind]) reads [UPDATE_AVAILABLE] (or [UPDATE_QUEUED] while its start
 * waits) whatever stop an earlier run of the whole area left, without that run's reason; a waiting row repeats no earlier refusal.
 *
 * **Remove** ([removePlan]): an area row's record goes as today ([TripCorridors.userRemove]); a pack row's every record naming
 * P, then P and its download; an update or a trail-network fetch is only stopped, and P stays until a second Remove.
 *
 * **Detail** (T386; T576: changed in the editor alone, [EDIT_SHAPE]): while a change frees tiles the row reads [RESHAPING], while a raise
 * downloads [ADDING_DETAIL] with its percent, and a raise that waits or stopped keeps the row's Saved with its line ([raiseLine]) and [START].
 *
 * **What the closed row says** (T576, ADR 0089): [Row.stateLine], made for the reader where [Row.state] is one of the fixed words that the routes
 * and the tests read. An area that is whole and current says nothing; a stopped one says why, in a few words made from its record's sentence
 * ([stopLine]), which the opened row has in full.
 *
 * The inputs are one class with defaults, so a third store (proposal 0055's dwell box) is one more field, not a new signature.
 *
 * **Two sections** (T421, ADR 0075: "Every holding listed", "Its own section"; the owner, 2026-12-02: "Section below, open"): every
 * row has a [Section]. [Section.YOURS], under [YOUR_AREAS], holds the maps and areas the user asked for, as above. [Section.APP],
 * under [BY_THE_APP] with its total ([appHeading]), always shown and never folded, holds what the app keeps by itself, in this order:
 * - the sky views' kept reads (records of [io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.isPeakRecord]'s kind,
 *   [peakRow]): titled by the view that kept it, its line naming what it holds, Show on map and Remove;
 * - while navigating, [TRIP_HELD] ([Inputs.trip], [tripRow]): the stretch ahead, no Remove, gone when navigation ends;
 * - [WORLD_OVERVIEW] ([Inputs.worldBytes], [worldRow]): the copy of the built-in overview, no Remove.
 * - T434 (ADR 0073, "the roads rows"): each country's [ROADS] row ([Inputs.roads], [roadsRow]): an area record ([RoadsRows]) titled
 *   by its country, its state words and buttons an area's, no Detail nor Rename (its shape and name are the country's); and,
 *   for each country an area touches without one ([Inputs.roadsOffers], [roadsOfferRow]), the row that offers it: [NOT_ON_PHONE] with
 *   [roadsGet] ("Get (about 28 MB)"), nothing fetched before that tap, no bytes counted.
 * Another kind the app holds by itself is one more input and one more row builder, placed in [appRows]. Every app row counts in the
 * offline budget ([IN_BUDGET]); [budgetRowsBytes] is the sum the budget figure ([Areas.budgetBytes]) is checked against.
 */
object OfflineMapList {
    /** A pack on the phone ([io.github.jasondorjeshort.dystopo.app.packs.PackManager.list]). [bounds] west, south, east, north. */
    data class Pack(
        val name: String, val bytes: Long, val usable: Boolean, val hasDem: Boolean, val hasVector: Boolean,
        val bounds: List<Double>? = null, val minZoom: Int? = null, val maxZoom: Int? = null, val attribution: String = "",
        val modifiedAt: Long = 0L, val errors: List<String> = emptyList(),
        /** T366: the deepest zooms of its map and its elevation archives (null: it has none), for its level ([DetailOutline.levelOf]). */
        val vectorMaxZoom: Int? = null, val demMaxZoom: Int? = null,
    )

    /** A pack download ([io.github.jasondorjeshort.dystopo.app.packs.PackDownloader.Job.json]), with T222's word and controls. */
    data class Job(
        val name: String, val state: String, val word: String, val percent: Double? = null, val update: Boolean = false,
        val graphOnly: Boolean = false, val sentence: String? = null, val error: String? = null, val actions: List<String> = emptyList(),
        val bytesDone: Long = 0L, val bytesTotal: Long? = null, val createdAt: Long = 0L,
    ) {
        /** A download this list shows: waiting, running, paused or stopped; a trail-network fetch only while it runs. */
        val shown: Boolean get() = if (graphOnly) state == "queued" || state == "running" else state in LIVE_JOB_STATES

        companion object {
            /** From a job's JSON (`GET /packs/download`'s `jobs`). */
            fun of(m: Map<String, Any?>): Job? {
                val name = m["name"] as? String ?: return null
                return Job(
                    name = name, state = m["state"] as? String ?: "", word = m["word"] as? String ?: "", percent = (m["percent"] as? Number)?.toDouble(),
                    update = m["update"] == true, graphOnly = m["graphOnly"] == true, sentence = m["sentence"] as? String,
                    error = (m["errorDetail"] ?: m["error"]) as? String, actions = (m["actions"] as? List<*>).orEmpty().map { it.toString() },
                    bytesDone = (m["bytesDone"] as? Number)?.toLong() ?: 0L, bytesTotal = (m["bytesTotal"] as? Number)?.toLong(),
                    createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L,
                )
            }
        }
    }

    /** The region job ([io.github.jasondorjeshort.dystopo.app.online.RegionDownload.json]): a row only while it has no download of its own. */
    data class RegionJob(
        val name: String, val state: String, val percent: Double? = null, val sentence: String? = null, val error: String? = null,
        val actions: List<String> = emptyList(), val bounds: List<Double>? = null, val startedAt: Long = 0L,
    ) {
        val shown: Boolean get() = state in REGION_STATES

        companion object {
            fun of(m: Map<String, Any?>, now: Long): RegionJob? {
                val name = m["name"] as? String ?: return null
                return RegionJob(
                    name = name, state = m["state"] as? String ?: "idle", percent = (m["percent"] as? Number)?.toDouble(), sentence = m["sentence"] as? String,
                    error = (m["errorDetail"] ?: m["error"]) as? String, actions = (m["actions"] as? List<*>).orEmpty().map { it.toString() },
                    bounds = (m["bbox"] as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() }?.takeIf { it.size == 4 },
                    startedAt = (m["elapsedMs"] as? Number)?.toLong()?.let { now - it } ?: now,
                )
            }
        }
    }

    /** The tile area download now ([AreaDownload.job]): [id] is its record's. [isNew] false when it downloads a record again; [wasDone]: one that was finished. [saved]: [AreaStanding.saved] as the download counts it, about once a second. */
    data class AreaJob(val id: String, val running: Boolean, val percent: Double? = null, val isNew: Boolean = true, val wasDone: Boolean = false, val saved: Double? = null)

    /**
     * What [rows] joins. [coverage] is the share on the phone per record id (records with no pack only; an unfinished one's by [Areas.savedShare]); [queued] the trips whose
     * corridor waits for another download ([TripCorridors.queued]); [older] the records [Areas.older] names, to whether they came
     * from another source ([Areas.fromOtherSource]); [catalog] the server catalog's status per pack name, from the catalog held;
     * [removing] the rows whose Remove runs.
     */
    data class Inputs(
        val packs: List<Pack> = emptyList(),
        val records: List<Areas.Record> = emptyList(),
        val removals: List<Areas.Removal> = emptyList(),
        val coverage: Map<String, Double?> = emptyMap(),
        val jobs: List<Job> = emptyList(),
        val regionJob: RegionJob? = null,
        val areaJob: AreaJob? = null,
        val queued: Set<String> = emptySet(),
        val catalog: Map<String, CatalogStatus> = emptyMap(),
        val older: Map<String, Boolean> = emptyMap(),
        val active: String? = null,
        val units: ContourUnits = ContourUnits.METERS,
        val now: Long = 0L,
        /** Row ids whose Remove runs now (the sheet's; a pack's removal has no [Areas.Removal]): they read Removing. */
        val removing: Set<String> = emptySet(),
        /** T242: the online cache's index is being built, so an area row's share is unknown: it says [INDEXING_LINE] instead. */
        val indexing: Boolean = false,
        /** T342: the maps that are off ([io.github.jasondorjeshort.dystopo.app.packs.PackManager.offNames]). */
        val off: Set<String> = emptySet(),
        /** T386: the changes freeing tiles now ([Areas.lowerings]): the row reads [RESHAPING] with their progress. */
        val lowerings: List<Areas.Lowering> = emptyList(),
        /** T386: per record whose raise of detail waits or runs, the estimated bytes of its added tiles ([Areas.raiseManifest]). */
        val raiseBytes: Map<String, Long> = emptyMap(),
        /** T406: the records whose download waits behind the area download running now ([AreaDownload.queued]). */
        val areaQueued: Set<String> = emptySet(),
        /**
         * T413: the records whose Update fetches the elevation alone ([AreaDownload.elevationOnly]) with no elevation update under way:
         * older in `dem` alone, their vector tiles held. One that an earlier run of the whole area left stopped (v0.1.47's cap refusal,
         * a Retry of it) reads Update available, not that run's stop.
         */
        val elevationBehind: Set<String> = emptySet(),
        /** T421: the stretch held for the trip while navigating ([AheadPrefetch.held]); null while not navigating. */
        val trip: Trip? = null,
        /** T421: the world overview's copy on storage ([io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview.storedBytes]); null: none. */
        val worldBytes: Long? = null,
        /** T421b: the bytes each kept peak read's pins hold, by record id ([Areas.peakBytes]); a read missing here shows its record's. */
        val peakBytes: Map<String, Long> = emptyMap(),
        /**
         * T432: the areas kept as tiles whose routes plan on end discs ([io.github.jasondorjeshort.dystopo.app.routing.AreaRouting.nearEndsOnly]).
         * T472: since an area's graph is built by partitions, only an area whose densest partition the heap guard refused (or one read
         * above z11 and too large for one pass), so a large area held at Full reads "With routing and place search".
         */
        val routesNearEnds: Set<String> = emptySet(),
        /** T434: the records that are roads rows ([RoadsRows.countryOf]), by id, to their country's name. */
        val roads: Map<String, String> = emptyMap(),
        /** T434: the countries an area touches with no roads row on the phone ([RoadsRows.offers]): each a row offering Get. */
        val roadsOffers: List<io.github.jasondorjeshort.dystopo.routing.RoadsLayer.Offer> = emptyList(),
        /**
         * T443d (the owner's "A day at a time"): per record id, the local days its automatic refresh needs, today counted, when some of
         * it waits for a later day ([AutoRefresh.waiting]): the row says [RefreshCount.daysLine] and offers [UPDATE_NOW].
         */
        val refreshDays: Map<String, Int> = emptyMap(),
        /**
         * T473: per record id, its route network's build ([RouteBuild]) while it runs, pauses, or was cancelled; T478: and `ready` or
         * `not built` for every other area a route plans on ([io.github.jasondorjeshort.dystopo.app.settings.BackgroundWorkState.rowRoutes]).
         */
        val routeBuilds: Map<String, RouteBuild> = emptyMap(),
        /** T508: an unfinished download goes on with the app closed ([continuesByItself]): its row says "Continues by itself", else [RESUME_WHILE_OPEN]. */
        val byItself: Boolean = true,
        /**
         * T573a: per record id, how it stands by its blocks ([Areas.standing]): what of it is on the phone and whether the source has newer. It
         * decides the row where it [AreaStanding.speaks], and a finished area's Update begins at the percent it has; one that is absent goes by
         * its record.
         */
        val standings: Map<String, AreaStanding> = emptyMap(),
        /** T573a: of [areaQueued], the finished areas whose Update began and was cut short: it goes on by itself, and the row says why it stopped. */
        val areaCut: Set<String> = emptySet(),
        /** T573a: the areas whose tiles are still being moved into blocks: a tap on one waits for that. */
        val tidying: Set<String> = emptySet(),
        /** T573a: when the loop asks its source again after a lost network; null: it may now. */
        val opensAt: Long? = null,
        /** T573a: the system stopped the downloads, so nothing goes on until its job or the user begins them again. */
        val stopped: Boolean = false,
        /** T573a: why the loop could not begin at all, for the rows of the areas that wait for it. */
        val trouble: String? = null,
        /** T573b: the tiles come from the public map source, which is asked for so much per tap: a row that waits for one says how many it still takes. */
        val public: Boolean = false,
        /** T585: per record id of an opened file's area, what is known of its files ([io.github.jasondorjeshort.dystopo.app.packs.MapFiles]). */
        val files: Map<String, FileRow> = emptyMap(),
        /** T587: the files' areas whose notes cannot be read ([FileAreas.unreadable]). */
        val unreadableFiles: Set<String> = emptySet(),
        /** T585: what the source is called that such an area can be updated from; null: there is none. */
        val updateFrom: String? = null,
        /** T618: the areas whose count is under way and of which nobody knows an earlier one: their rows say [COUNTING], and nothing that the count may deny. */
        val counting: Set<String> = emptySet(),
        /** T618: the areas whose count failed: what is here of them is not known, and their rows say so ([DETAILS_UNREAD], [NOT_FINISHED]). */
        val uncounted: Set<String> = emptySet(),
        /** T573c: per record that trips alone ask for, those trips; an area that the user asked for as well is his and not here. */
        val ofTrips: Map<String, Set<String>> = records.mapNotNull { r -> r.tripId?.let { r.id to setOf(it) } }.toMap(),
    )

    /** T618: what a count of [r] is of: another one of any of these is another count ([CountMemo.Of.its]). */
    fun countedAs(r: Areas.Record): List<Any?> = listOf(r.area, r.source, r.versions, r.state, r.raise, r.madeInBlocks, r.blocksOnly, r.byBlocks)

    /**
     * T618: the list [i] with the [records] of now, drawn before anything is read again: an area that is not as it was then ([countedAs]) is counted anew, so
     * nothing that was counted of it is said any more. Pure, tested.
     */
    fun reopened(i: Inputs, records: List<Areas.Record>): Inputs {
        if (records === i.records) return i
        val was = i.records.associateBy { it.id }
        val other = records.filter { r -> AreaCounts.counts(r) && was[r.id]?.let { it === r || countedAs(it) == countedAs(r) } != true }.mapTo(HashSet()) { it.id }
        if (other.isEmpty()) return i.copy(records = records)
        return i.copy(
            records = records, counting = i.counting + other, coverage = i.coverage - other, standings = i.standings - other, older = i.older - other,
            uncounted = i.uncounted - other, elevationBehind = i.elevationBehind - other, areaQueued = i.areaQueued - other, areaCut = i.areaCut - other,
        )
    }

    /** T618 (ADR 0031, listed for the owner): the word of an area whose count is under way; its closed row says [INDEXING_LINE]. */
    const val COUNTING = "Counting"

    /**
     * T573a: the areas that wait for their turn as their rows show them, [Inputs.areaQueued] and [Inputs.areaCut], of those that a tap asks for
     * ([waiting]). An unfinished area that a pass was cut short for is in neither: its record says why, and that it goes on. Pure.
     */
    fun waits(waiting: Collection<String>, records: List<Areas.Record>, tidying: Set<String>): Pair<Set<String>, Set<String>> {
        val cut = records.filter { it.error != null && it.id !in tidying }.associate { it.id to it.isWhole } // a tap clears what stood there before
        return waiting.filterTo(LinkedHashSet()) { cut[it] != false } to waiting.filterTo(LinkedHashSet()) { cut[it] == true }
    }

    /** T573a (ADR 0031, listed for the owner): a tap that waits for the area's tiles to be moved into blocks. */
    const val QUEUED_FOR_TIDYING = "Starts by itself once the maps on this phone are tidied."

    /** T573a (ADR 0031, listed for the owner): a finished area of which some was never fetched, or is gone: its row stays [SAVED] and offers [UPDATE]. */
    const val SOME_MISSING = "Some of it is not on this phone yet. Update fetches the rest."

    // T473
    /** T473: an area's route network build for its row: [state] `running`, `paused` or `cancelled` (T478: or `ready`, `not built`); [done] of [total] pieces (0: not counted yet). */
    data class RouteBuild(val state: String, val done: Int = 0, val total: Int = 0)

    /** T473 (ADR 0031, listed for the owner): the row's Build, which starts a cancelled build again (under the notification). */
    const val BUILD_ROUTES = "Build routes"

    /** T473: the words of a route network build, after [AREA_WORDS]' download words for the rows they concern (an area held whole). */
    val ROUTE_BUILD_WORDS = listOf(BUILDING)

    /**
     * T478 (in place of T473's build line; ADR 0031, listed for the owner): the row's status line from [RouteBuild] (`running`,
     * `paused`, `cancelled`, `ready`, `not built`): "Routes: ready", "Routes: building 40 %", "Routes: not built", "Routes:
     * cancelled" (with [BUILD_ROUTES]) ([io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.routesLine]). Pure, tested.
     */
    fun routeBuildLine(b: RouteBuild): String = io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.routesLine(
        if (b.state == "running") io.github.jasondorjeshort.dystopo.app.settings.BackgroundWork.BUILDING else b.state, b.done, b.total,
    )
    // end T473

    // T585 (ADR 0031, listed for the owner)
    /** An opened file's area: its note, and the percent while its file is unpacked. */
    data class FileRow(val area: FileAreas.Area, val percent: Int? = null)

    const val ADDING_FILE = "Adding the file"
    const val UPDATE_FROM = "Update from "
    const val FILE_WHOLE = "The app keeps its copy of the whole file and draws the map from it."
    const val FILE_CHANGED = "The app's copy of this file is not the one that was added. Open the file again."
    const val FILE_MISSING = "The app's copy of this file is gone. Open the file again."
    const val FILE_AGAIN = "Open the file again to have it back."
    const val FILE_REFUSED = "This file cannot be split into parts"
    const val FILE_FAULTY = "This file has an error, so it stays as it is" // T587: every tile of it can be read, and yet it is not what it says
    const val FILE_WAITS = "Adding the file stopped. It goes on by itself."
    const val FILE_STOPPED = "Adding the file did not finish"

    // T587 (ADR 0031, listed for the owner): the same of a map file of an app before the areas, which the user never opened and may not have elsewhere.
    const val TIDYING_FILE = "Tidying this map"
    const val TIDYING_WAITS = "Tidying this map stopped. It goes on by itself."
    const val TIDYING_STOPPED = "Tidying this map did not finish"
    const val MAP_FILE_WHOLE = "The app keeps the whole file and draws the map from it."
    const val MAP_FILE_KEPT = "The app keeps the whole file."
    const val MAP_FILE_CHANGED = "The file of this map is not the one it was, so it stays as it is."
    const val MAP_FILE_MISSING = "The file of this map cannot be found. It may be on storage that is not connected."
    const val FILE_REST = "The rest still works."
    const val FILE_UNREADABLE = "This map cannot be read now"
    const val NO_WAY_BACK = "It cannot be brought back from this phone."
    const val NO_WAY_BACK_BUT = "It cannot be brought back from this phone, unless you open the file again."

    /** "Some of its elevation is missing. The rest still works.", of what neither the store nor a file has any more. No word of Remove: what is left is all there is. */
    fun filePartLine(a: FileAreas.Area): String {
        val short = a.archives.filter { it.lost > 0 }
        fun of(l: List<FileAreas.Archive>) = l.sortedBy { it.layer != BlockLayer.MAP }.joinToString(" and ") { if (it.layer == BlockLayer.MAP) "map detail" else "elevation" }
        val (all, some) = short.partition { it.lost >= it.pieces }
        val what = listOfNotNull(some.takeIf { it.isNotEmpty() }?.let { "some of its ${of(it)}" }, all.takeIf { it.isNotEmpty() }?.let { "all of its ${of(it)}" }).joinToString(" and ")
        return listOfNotNull(
            "${what.replaceFirstChar { it.uppercase() }} is missing.", FILE_REST.takeIf { all.size < a.archives.size }, if (a.pack == null) again(FILE_AGAIN, a) else null,
        ).joinToString(" ")
    }

    /** What Remove's question says of a file's area before any figure: its blocks, and a copy that is still there, are the only ones the app knows of. */
    fun noWayBack(a: FileAreas.Area): String = if (a.pack != null) NO_WAY_BACK else again(NO_WAY_BACK_BUT, a)

    /** "rainier-dem.pmtiles is incomplete and cannot be drawn" */
    fun fileShortLine(file: String): String = "$file is incomplete and cannot be drawn"

    /** "Needs 1.2 GB free to finish. The map works meanwhile." */
    fun fileSpaceLine(needBytes: Long): String = "Needs ${sizeText(needBytes)} free to finish. The map works meanwhile."

    /** "12 tiles of the file cannot be read". */
    fun fileUnreadLine(n: Long): String = if (n == 1L) "1 tile of the file cannot be read" else String.format(Locale.US, "%,d tiles of the file cannot be read", n)

    /** [line] as it is true of [a]: only all the files of an area, opened together, are that area again ([FileAreas.idOf]). */
    private fun again(line: String, a: FileAreas.Area): String = if (a.archives.size > 1) line.replace("the file again", "the files again") else line

    /** The closed row's line of a file's area, with its tone; null: all of it is in the app's store. */
    fun fileLine(f: FileRow): Pair<String, Tone>? {
        val pack = f.area.pack != null
        val adding = if (pack) TIDYING_FILE else ADDING_FILE
        if (f.percent != null) return percentLine(adding, f.percent.toDouble()) to Tone.BUSY
        if (f.area.archives.any { it.lost > 0 }) return filePartLine(f.area) to Tone.BAD
        // T587: another file in a pack's place is not this area's, whose store has it all.
        val open = f.area.archives.filter { it.first == null || it.stays == FileAreas.Stays.CHANGED && !it.isPack }
        val x = open.firstOrNull { it.stays != null } ?: return if (open.isEmpty()) null else adding to Tone.BUSY
        open.firstOrNull { it.stays == FileAreas.Stays.DAMAGED && it.isShort }?.let { return fileShortLine(it.display) to Tone.BAD }
        return when (x.stays!!) {
            FileAreas.Stays.SPACE -> fileSpaceLine(x.need) to Tone.PLAIN
            FileAreas.Stays.DAMAGED -> if (open.all { it.unread == 0L }) FILE_FAULTY to Tone.PLAIN else fileUnreadLine(open.sumOf { it.unread }) to Tone.PLAIN
            FileAreas.Stays.REFUSED -> FILE_REFUSED to Tone.PLAIN
            FileAreas.Stays.CHANGED -> (if (pack) MAP_FILE_CHANGED else again(FILE_CHANGED, f.area)) to Tone.BAD
            FileAreas.Stays.MISSING -> (if (pack) MAP_FILE_MISSING else again(FILE_MISSING, f.area)) to Tone.BAD
            FileAreas.Stays.FAILED -> if (x.tries < FileAreas.MOST_TRIES) (if (pack) TIDYING_WAITS else FILE_WAITS) to Tone.BUSY else (if (pack) TIDYING_STOPPED else FILE_STOPPED) to Tone.PLAIN
        }
    }

    /** "Map data of 20 Dec 2026", or, of a file that does not say it, "File of 20 Dec 2026". */
    fun fileDateLine(a: FileAreas.Area, locale: Locale = Locale.getDefault(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        (if (a.dataMs != null) "Map data of " else "File of ") +
            java.time.Instant.ofEpochMilli(a.dateMs).atZone(zone).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))

    private fun fileRow(r: Areas.Record, i: Inputs): Row {
        val f = i.files[r.id] ?: return Row(
            AREA + r.id, r.name, 0L, if (r.id in i.unreadableFiles) FILE_UNREADABLE else NOT_ON_PHONE, Tone.BAD, areaDetailLines(r.area), listOf(SHOW_ON_MAP, REMOVE), r.area.bounds.toList(), null, r.id, r.createdAt, level = recordLevel(r),
            removeWarns = NO_WAY_BACK.takeIf { r.id in i.unreadableFiles },
        )
        val a = f.area
        val map = a.archive(BlockLayer.MAP)
        val dem = a.archive(BlockLayer.ELEVATION)
        val said = fileLine(f)
        val stays = a.archives.any { it.first == null && it.stays in KEPT_WHOLE }
        val detail = arrayListOf(if (map != null && dem != null) HOLDS_ALL else if (map != null) HOLDS_VECTOR else HOLDS_TERRAIN)
        if (stays) detail += if (a.pack == null) FILE_WHOLE else if (a.archives.any { it.stays == FileAreas.Stays.REFUSED || it.isShort }) MAP_FILE_KEPT else MAP_FILE_WHOLE
        detail += "From the file ${a.archives.joinToString(" and ") { it.display }}"
        detail += fileDateLine(a)
        detail += NEVER_CLEARED
        detail += areaDetailLines(r.area)
        a.archives.map { it.attribution }.filter { it.isNotEmpty() }.distinct().forEach { detail += it }
        val actions = arrayListOf(SHOW_ON_MAP)
        if (f.percent == null) i.updateFrom?.let { actions += UPDATE_FROM + it }
        actions += listOf(RENAME, EDIT_SHAPE, REMOVE)
        return Row(
            AREA + r.id, r.name, a.bytes, said?.first ?: SAVED, said?.second ?: Tone.GOOD, detail, actions, r.area.bounds.toList(), null, r.id, r.createdAt, stateLine = said?.first,
            level = DetailOutline.levelOf(map?.maxZoom, dem?.maxZoom), removeWarns = noWayBack(a),
        )
    }

    /** What makes the copy stay for good. */
    private val KEPT_WHOLE = setOf(FileAreas.Stays.DAMAGED, FileAreas.Stays.REFUSED)

    fun updateQuestion(name: String, source: String) = "Update $name from $source?"

    /** What "Update from ..." does and what goes by it: the file's [a], in favour of [new]. */
    fun updateLoses(a: FileAreas.Area, new: AreaOfInterest, locale: Locale = Locale.getDefault(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val deeper = a.archives.filter { it.maxZoom > new.maxZoom }.maxOfOrNull { it.maxZoom }
        return "The new map is downloaded first. The file's own map goes part by part as the new parts arrive: ${fileDateLine(a, locale, zone).replaceFirstChar { it.lowercase() }}, ${sizeText(a.bytes)}." +
            (deeper?.let { " Its detail past zoom ${new.maxZoom} goes for good." } ?: "") + (if (a.pack == null) again(" To have it back, open the file again.", a) else "")
    }

    /**
     * What the Remove of the area that was to take a file's place says of the file's [a]: some of the layers in [lost] is gone for good
     * ([FileAreas.lostShare]; no figure, as that share counts files of the store and not ground).
     */
    fun fileComesBack(a: FileAreas.Area, lost: Set<BlockLayer>): String {
        if (lost.isEmpty()) return "The map from your file comes back whole."
        val parts = listOf(BlockLayer.MAP to "map detail", BlockLayer.ELEVATION to "elevation").filter { it.first in lost }.map { "some of its ${it.second}" }
        val gone = if (parts.size > 1) "were replaced and are gone" else "was replaced and is gone"
        return again("The map from your file comes back, but not whole: ${parts.joinToString(" and ")} $gone for good${if (a.pack == null) ", unless you open the file again" else ""}.", a)
    }
    // end T585

    /**
     * T421: the trip's stretch: [bytes] only its pins hold (null while the cache's index is built), the route's [name], the box of
     * the segments held ([bounds], west, south, east, north) and how many [segments].
     */
    data class Trip(val bytes: Long?, val name: String?, val bounds: List<Double>?, val segments: Int = 0, val aheadM: Double = 3000.0)

    /** T421: the list's two sections, in their order on the screen. */
    enum class Section(val key: String) { YOURS("yours"), APP("app") }

    /** How a row's state word reads: [BUSY] rows go first; [BAD] and [GOOD] colour the word. */
    enum class Tone { BUSY, BAD, GOOD, PLAIN }

    /**
     * One row: [id] `pack:<name>` or `area:<record id>`; [bytes] on the phone (or the download's size); [state] the one word;
     * [detail] what a tap opens; [actions] the labels the opened row offers, in order; [bounds] west, south, east, north.
     */
    data class Row(
        val id: String, val name: String, val bytes: Long, val state: String, val tone: Tone, val detail: List<String>, val actions: List<String>,
        val bounds: List<Double>?, val pack: String?, val recordId: String?, val sortAt: Long,
        /** T342: the row's "Use on this phone" switch: true when the map is off, false on, null for a row without one. */
        val off: Boolean? = null,
        /**
         * T366: the detail its outline and swatch show ([DetailOutline.levelOf]: a pack by its archives' zooms, else by its newest
         * record's; [DetailOutline.Level.OFF] while [off]); null for a row with nothing to say it by.
         */
        val level: DetailOutline.Level? = null,
        /** T421: the section it is listed under. */
        val section: Section = Section.YOURS,
        /** T434: the line drawn in place of the size under the title (a roads offer's "About 32 MB to get"), null for the size. */
        val sizeLine: String? = null,
        /** T576: what the closed row says of its state; null: nothing, all of it is here and current. */
        val stateLine: String? = state,
        /** T587: what Remove's question says at once, before its figure is worked out; null: nothing. */
        val removeWarns: String? = null,
    ) {
        /** The key a tap toggles in [Areas.detailOpen]: the record id for an area row (as T221's `POST /areas/ui?detail=`), else [id]. */
        val detailKey: String get() = if (id.startsWith(AREA)) recordId ?: id else id

        fun json(open: Boolean = false, night: Boolean = false): Map<String, Any?> = linkedMapOf(
            "id" to id, "name" to name, "bytes" to bytes, "state" to state, "tone" to tone.name.lowercase(), "detail" to detail, "actions" to actions,
            "pack" to pack, "recordId" to recordId, "bounds" to bounds, "detailOpen" to open, "off" to off,
            // T366: the level's key and its outline in the palette shown ([night]: the map's night style)
            "level" to level?.key, "outline" to level?.let { DetailOutline.look(it, night).json() + ("night" to night) },
            "section" to section.key, // T421
            "sizeLine" to sizeLine, // T434
            "stateLine" to stateLine, // T576
            "removeWarns" to removeWarns, // T587
        )
    }

    const val PACK = "pack:"
    const val AREA = "area:"
    /** T421: the rows of the app's own holdings that are no record ([TRIP_ID], [WORLD_ID]). */
    const val APP = "app:"
    /** T434: a roads row offered (no record yet): `app:roads:<country code>`. */
    const val ROADS_OFFER = "app:roads:"
    const val TRIP_ID = "app:trip"
    const val WORLD_ID = "app:world"

    // T421 (ADR 0075; ADR 0031: the owner adjusts the words): the sections and the app's rows.
    const val YOUR_AREAS = "Your areas"
    const val BY_THE_APP = "Downloaded by the app"
    const val TRIP_HELD = "Held for this trip"
    const val WORLD_OVERVIEW = "World overview (built in)"
    /** The trip's row's word while navigation runs. */
    const val IN_USE = "In use"
    /** The trip's row's first line, the stretch ahead ([Trip.aheadM]) in the user's units: "3 km", "1.9 mi". */
    fun tripLine(aheadM: Double, units: ContourUnits): String {
        val ahead = if (units == ContourUnits.FEET) io.github.jasondorjeshort.dystopo.render.UnitFormat.distance(aheadM, units) else "${Math.round(aheadM / 1000)} km"
        return "Map and terrain for the next $ahead of your route, kept while you navigate."
    }
    const val WORLD_LINE = "Coasts, borders, and country and city names, zooms 0 to 5, where no other map is."
    const val WORLD_KEPT = "Comes with the app; it cannot be removed."
    // T434 (ADR 0073, ADR 0075; ADR 0031: the owner adjusts the words): the roads rows.
    const val ROADS = "Roads for long routes"
    /** A roads row's title: "Roads for long routes, Canada". */
    fun roadsTitle(country: String): String = "$ROADS, $country"
    const val ROADS_LINE = "Major roads (motorways, trunk and primary roads) of the whole country, for long routes between your areas. Distances on them are approximate."
    const val ROADS_OFFER_LINE = "Long routes between your areas need these major roads. Nothing is downloaded until you tap Get."
    /** The offer's action: "Get (about 28 MB)". */
    fun roadsGet(bytes: Long): String = "$ROADS_GET${aboutSize(bytes)})"
    const val ROADS_GET = "Get (about "
    /** The trip's row while the online cache's index is built: its size is not known yet. */
    const val TRIP_COUNTING = "Its size is known once the map tiles are counted."

    // The state words (ADR 0031: the owner adjusts them after the build). A percent follows the first three where known.
    const val REMOVING = "Removing"
    const val NEEDS_NEWER = "Needs a newer app"
    const val DOWNLOADING = "Downloading"
    const val UPDATING = "Updating"
    const val BUILDING = "Building"
    const val FETCHING_TRAILS = "Fetching the trail network"
    const val PAUSED = "Paused"
    const val WAITING = "Waiting"
    /** T406: an update (a map on the phone downloaded again) that waits behind another download. */
    const val UPDATE_QUEUED = "Update queued"
    const val STOPPED = "Download stopped"
    const val NOT_ON_PHONE = "Not on this phone"
    const val PART_SAVED = "Part saved"
    const val INCOMPLETE = "Incomplete"
    const val UPDATE_AVAILABLE = "Update available"
    const val SAVED = "Saved"
    const val MAY_BE_CLEARED = "May be cleared"

    /** The words a pack row can take, in the table's order; [AREA_WORDS] an area row's. */
    val PACK_WORDS = listOf(REMOVING, DOWNLOADING, UPDATING, BUILDING, FETCHING_TRAILS, PAUSED, UPDATE_QUEUED, WAITING, STOPPED, NOT_ON_PHONE, INCOMPLETE, UPDATE_AVAILABLE, SAVED)
    val AREA_WORDS = listOf(REMOVING, NEEDS_NEWER, DOWNLOADING, UPDATING, UPDATE_QUEUED, WAITING, STOPPED, PART_SAVED, UPDATE_AVAILABLE, SAVED, MAY_BE_CLEARED)

    // T386 (ADR 0031): a change of detail. Its words come before the table's for the rows it concerns (a raise or a lower under
    // way); a raise that waits or stopped reads Saved or May be cleared, since the area holds its old detail whole.
    const val RESHAPING = "Changing shape" // T575
    const val REDETAILING = "Changing detail" // T575: an edit of the detail alone, up or down
    const val ADDING_DETAIL = "Adding detail"
    /** The words of a change of detail, before [AREA_WORDS]' for the rows it concerns. */
    val DETAIL_WORDS = listOf(RESHAPING, REDETAILING, ADDING_DETAIL)
    /** The row's Start on a raise of detail that waits. */
    const val START = "Start"
    // end T386

    // T573b (ADR 0089, ADR 0031): an unfinished area says what of it is saved, whatever stopped it or an older app wrote.
    /** "60% saved", rounded down and never 100% of what is not finished; [PART_SAVED] while the share [here] is not known. */
    fun savedShare(here: Double?): String = here?.let { "${floor(it * 100).toInt().coerceIn(0, 99)}% saved" } ?: PART_SAVED
    /** The line of an area that waits for a tap on the public map source: "Continue (about 3 more taps)". */
    fun tapsLine(taps: Int): String = "$CONTINUE (about $taps more ${if (taps == 1) "tap" else "taps"})"
    /** What the public map source gives per tap, under [tapsLine] (AreaLimit's numbers). */
    const val PER_TAP = "The public map source allows 3,000 tiles or 50 MB per tap."
    /** "3 places could not be fetched": blocks that failed three times, asked for again only by [RETRY] or another tap. */
    fun heldBackLine(blocks: Int): String = "$blocks ${if (blocks == 1) "place" else "places"} could not be fetched"
    /** Whether [error] is a line that [heldBackLine] says better: that it kept failing, or how many tiles failed; or there is none. */
    private fun failedLine(error: String?): Boolean = error == null || error == RESUME_STOPPED || error == UPDATE_STOPPED || FAILED_TILES.matches(error)
    // end T573b

    // T464 (ADR 0074's amendment, ADR 0031): a download stopped at the cap's 50 MB waits for its tap, which continues it.
    /** The row's action that goes on from where the limit of one tap stopped it, in Retry's place. */
    const val CONTINUE = "Continue"
    /** T575 (ADR 0089): opens the editor on the area's shape and detail ([AreaPicker.startEdit]). */
    const val EDIT_SHAPE = "Edit shape"

    /**
     * T464: [r]'s download stopped at the cap's 50 MB and waits for its tap ([AreaDownload]'s run end: partial, the resumes stopped for
     * the cap, its line one of the 50 MB's or none, never the plan's refusal over 3,000 tiles); not a raise of detail (its Start continues it).
     * Pure, tested.
     */
    fun capWaits(r: Areas.Record): Boolean =
        r.opaque == null && r.pack == null && r.raise == null && r.state == "partial" && (r.autoResume?.stopped == AutoResume.STOP_CAP || r.autoResume?.stopped == AutoResume.STOP_REFUSED && saysSaved(r.error.orEmpty())) && r.error?.let(::saysCap) != false

    /** T573a: whether [line] is one of those with which an area waits for a tap: its 50 MB or its 3,000 tiles are spent, or it never had one. */
    fun saysCap(line: String): Boolean = line.startsWith(CAP_STOP_PREFIX) || line.startsWith(CAP_TILES_PREFIX) || line == WAITS_FOR_TAP || saysSaved(line)

    /** T575: whether [line] begins by saying that an edit is saved, whether or not its download may go. */
    private fun saysSaved(line: String): Boolean = line.startsWith(EDIT_SAVED) || line.startsWith(EDIT_DETAIL_SAVED)

    // end T464

    // T576 (ADR 0089, ADR 0031): the closed row's line, where it is not one of the words above.
    const val MAP_READY_ADDING = "Map ready, adding detail"
    /** Added detail that waits for its Start, or stopped: the opened row says which and why. */
    const val DETAIL_NOT_ADDED = "Map ready, detail not added"
    const val NOT_FINISHED = "Not finished"
    /** After "60% saved" or [NOT_FINISHED]: what one tap may take from the public map source is spent. */
    const val FOR_MORE = "$CONTINUE for more"
    const val DETAILS_UNREAD = "Details could not be read"
    /** [SOME_MISSING] in short. */
    const val SOME_NOT_HERE = "Some of it is not on this phone"

    /** "Downloading: 60%"; the word alone when the percent is not known. Never 100% before the end. */
    fun percentLine(word: String, percent: Double?): String = percent?.let { "$word: ${floor(it).toInt().coerceIn(0, 99)}%" } ?: word

    /** An unfinished area that nothing went wrong with: the app closed, or the user stopped it. */
    fun pausedLine(here: Double?): String = here?.let { percentWord(PAUSED, it * 100, at = true) } ?: NOT_FINISHED

    /**
     * Why a download stopped, in a few words made from the sentence [error] that its record keeps: an older app's record reads as well. [update]: of
     * an area that is whole, which lost nothing. Null: no sentence with a short form. Pure, tested.
     */
    fun stopLine(error: String?, update: Boolean): String? {
        fun stopped(why: String) = if (update) "Update stopped: $why" else "Stopped: $why"
        return when {
            error == null -> null
            error == PHONE_FULL -> stopped("the phone is full")
            error == RESUME_STALLED -> (if (update) "Update paused" else "Paused") + ": the network stopped answering"
            error == RESUME_STOPPED || error == UPDATE_STOPPED -> stopped("it kept failing")
            "without a map source" in error || AreaDownload.NO_SOURCE in error -> // T575: after a shape or a detail that was saved
                stopped("no map source")
            saysBudget(error) -> stopped("over the storage budget")
            else -> null
        }
    }
    // end T576

    // The actions, by their labels.
    const val SHOW_ON_MAP = "Show on map"
    /** T361 (ADR 0066, the owner's name): makes the map the one the app opens on and the tie between two maps of equal depth. */
    const val START_HERE = "Start here"
    const val UPDATE = "Update"
    /** T443d: an area whose automatic refresh goes on over several days: a tap finishes it now, uncounted. */
    const val UPDATE_NOW = "Update now"
    const val DOWNLOAD_AGAIN = "Download again"
    const val RETRY = "Retry"
    const val RESUME_NOW = "Resume now"
    const val STORAGE = "Storage"
    const val DISMISS = "Dismiss"
    const val RENAME = "Rename"
    const val KEEP = "Keep on this phone"
    const val ALLOW_CLEARING = "Allow clearing"
    const val REMOVE = "Remove"

    // The detail lines that are not a record's own (ADR 0031).
    const val HOLDS_ALL = "With routing and place search"
    const val HOLDS_VECTOR = "With routing and place search, no terrain"
    const val HOLDS_TERRAIN = "Terrain only"
    /**
     * T377 (ADR 0031): an area kept as tiles: its places are searchable. T432 (ADR 0073, layer A): and routes plan on its own
     * route network, built from its tiles ("Map and place search, no routes" before).
     */
    const val HOLDS_TILES = "With routing and place search"
    /**
     * T432 (ADR 0031): an area kept as tiles too large for one route network on this phone: routes plan near each end (ADR 0073's
     * end discs), so a route between ends far apart in it may not be found. T465: since T448 a drive crosses it on the major
     * roads, so the line no longer says it is too large to route across.
     */
    const val HOLDS_TILES_NEAR_ENDS = "With place search; routes plan in full detail near their ends, and drives cross it on the major roads"
    /** T449 (ADR 0075, ADR 0031): a "Main roads only" area: its z7 major roads, for long routes (layer B); no map detail, no search. */
    const val HOLDS_MAIN_ROADS = "Main roads only, for long routes: no terrain, paths or places"
    const val NEVER_CLEARED = "Never cleared; outside the budget"
    const val IN_BUDGET = "Counts in the budget"
    const val CLEARED_FIRST = "Counts in the budget; cleared first when space runs short"
    /** T361: the line on the map [START_HERE] chose; depth decides first since T354, this map only breaks a tie. */
    const val STARTS_HERE = "The app opens on this map. Where another map is just as detailed, this one is shown."
    const val REMOVE_STOPS_ONLY = "Remove stops this download; the map stays until you remove it again."
    /** T242: where an area row's share would be while the online cache's index is built. */
    const val INDEXING_LINE = io.github.jasondorjeshort.dystopo.app.online.TileCache.INDEXING_LINE
    /**
     * T416 (ADR 0031): a start (Update, Download again, Retry) tapped while the online cache's index is built waits for it
     * ([AreaDownload.startOrQueue]): the row reads Update queued (or Waiting) with this line, and starts by itself.
     */
    const val QUEUED_FOR_COUNT = "Starts by itself once the map tiles are counted."

    private val LIVE_JOB_STATES = setOf("queued", "running", "paused", "failed")
    private val REGION_STATES = setOf("building", "downloading", "paused", "failed")
    private val FAILED_RECORD = setOf("failed", "cancelled", "refused")

    /** The rows, running or stopped first (a removal keeps its place: T221), then newest first. */
    fun rows(i: Inputs): List<Row> {
        val live = i.records.map { it.id }.toSet()
        val removals = i.removals.filter { it.record.id !in live }
        val names = LinkedHashSet<String>()
        i.packs.forEach { names += it.name }
        i.records.forEach { r -> if (r.opaque == null && !ofFile(r)) r.pack?.let { names += it } }
        i.jobs.filter { it.shown }.forEach { names += it.name }
        i.regionJob?.takeIf { it.shown }?.let { names += it.name }
        removals.forEach { x -> if (x.record.opaque == null && !ofFile(x.record)) x.record.pack?.let { names += it } }
        val out = ArrayList<Row>()
        for (p in names) out += packRow(p, i, removals)
        for (r in i.records) if (r.pack == null || r.opaque != null) out += areaRow(r, i) else if (ofFile(r)) out += fileRow(r, i) // T585
        for (x in removals) if (x.record.pack == null || x.record.opaque != null || ofFile(x.record)) out += removingAreaRow(x, i)
        for ((k, row) in out.withIndex()) if (row.id in i.removing && !row.state.startsWith(REMOVING)) out[k] = row.copy(state = REMOVING, tone = Tone.BUSY, actions = emptyList(), stateLine = REMOVING)
        val order = compareByDescending<Row> { it.tone == Tone.BUSY && !it.state.startsWith(REMOVING) }.thenByDescending { it.sortAt }.thenBy { it.id }
        // T421: the user's rows, then the app's: its kept reads in the same order, then the trip's and the overview's
        val (app, yours) = out.partition { it.section == Section.APP }
        return yours.sortedWith(order) + app.sortedWith(order) + appRows(i)
    }

    private fun ofFile(r: Areas.Record) = r.opaque == null && FileAreas.isMount(r.pack)

    /** T421: the app's rows that are no record, in their order (a new kind of holding is one more line here). */
    private fun appRows(i: Inputs): List<Row> = i.roadsOffers.map { roadsOfferRow(it) } + listOfNotNull(i.trip?.let { tripRow(it, i.units) }, i.worldBytes?.let { worldRow(it) })

    /**
     * T434: a roads row offered for a country an area touches: [NOT_ON_PHONE], its line and size, one action [roadsGet]; no bytes (it
     * holds nothing yet, so the section's total and the budget do not count it).
     */
    fun roadsOfferRow(o: io.github.jasondorjeshort.dystopo.routing.RoadsLayer.Offer): Row =
        Row(ROADS_OFFER + o.country, roadsTitle(o.name), 0L, NOT_ON_PHONE, Tone.PLAIN, listOf(ROADS_LINE, ROADS_OFFER_LINE, String.format(Locale.US, "About %s, %,d map tiles at zoom 7", aboutSize(o.bytes), o.tiles)),
            listOf(roadsGet(o.bytes)), null, null, null, 0L, section = Section.APP, sizeLine = roadsOfferSize(o.bytes))

    /**
     * T434: a roads row on the phone: [areaRow]'s state, lines and actions (Continue, Retry, Remove) under its title, its first
     * line [ROADS_LINE] in place of the routing one, no Rename, in the app's section.
     */
    private fun roadsRow(r: Areas.Record, i: Inputs, country: String): Row {
        val row = areaRow(r, i.copy(roads = emptyMap()), roads = true)
        val detail = row.detail.toMutableList()
        if (detail.isNotEmpty() && (detail[0] == HOLDS_TILES || detail[0] == HOLDS_TILES_NEAR_ENDS || detail[0] == HOLDS_MAIN_ROADS)) detail[0] = ROADS_LINE else detail.add(0, ROADS_LINE)
        return row.copy(name = roadsTitle(country), detail = detail, actions = row.actions.filter { it != RENAME }, section = Section.APP, level = null)
    }

    /** T421: the trip's row: no Remove (navigation lets it go); Show on map once a segment is held. */
    fun tripRow(t: Trip, units: ContourUnits = ContourUnits.METERS): Row {
        val detail = arrayListOf(tripLine(t.aheadM, units), IN_BUDGET)
        t.name?.takeIf { it.isNotBlank() }?.let { detail += "Route: $it" }
        if (t.bytes == null) detail += TRIP_COUNTING
        t.bounds?.let { detail += boundsLine(it) }
        return Row(TRIP_ID, TRIP_HELD, t.bytes ?: 0L, IN_USE, Tone.GOOD, detail, listOfNotNull(SHOW_ON_MAP.takeIf { t.bounds != null }), t.bounds, null, null, 0L, section = Section.APP)
    }

    /** T421: the world overview's row: its copy's size; no actions (the app restores it, and it covers the whole world). */
    fun worldRow(bytes: Long): Row =
        Row(WORLD_ID, WORLD_OVERVIEW, bytes, SAVED, Tone.GOOD, listOf(WORLD_LINE, IN_BUDGET, WORLD_KEPT), emptyList(), null, null, null, 0L, section = Section.APP, stateLine = null)

    /** T421: the heading of the app's section with its total: "Downloaded by the app · 96 MB" (the size never split over two lines). */
    fun appHeading(rows: List<Row>): String = "$BY_THE_APP · ${sizeText(rows.filter { it.section == Section.APP }.sumOf { it.bytes }).replace(' ', '\u00A0')}"

    /**
     * T421 (ADR 0075's prediction: "the budget's figure equals the sum of the rows within 1 MB"): the bytes of the rows that count in
     * the offline budget: the app's rows and the areas kept ([IN_BUDGET]). A map (outside the budget) and an area that may be cleared
     * are left out, as [Areas.budgetBytes] leaves them. Pure.
     */
    fun budgetRowsBytes(rows: List<Row>): Long = rows.filter { it.section == Section.APP || IN_BUDGET in it.detail }.sumOf { it.bytes }

    private fun packRow(p: String, i: Inputs, removals: List<Areas.Removal>): Row {
        val pack = i.packs.firstOrNull { it.name == p }
        val recs = i.records.filter { it.pack == p && it.opaque == null }.sortedByDescending { it.createdAt }
        val newest = recs.firstOrNull()
        val removal = removals.firstOrNull { it.record.pack == p && it.record.opaque == null }
        val job = i.jobs.firstOrNull { it.name == p && it.shown }
        val region = i.regionJob?.takeIf { it.name == p && it.shown && job == null }
        val usable = pack != null && (pack.usable || (pack.hasVector && !pack.hasDem))
        val update = i.catalog[p] == CatalogStatus.UPDATE
        val (state, tone) = when {
            removal != null -> removingWord(removal) to Tone.BUSY
            job != null -> jobWord(job)
            region != null -> regionWord(region)
            pack == null -> NOT_ON_PHONE to Tone.BAD
            !usable -> INCOMPLETE to Tone.BAD
            update -> UPDATE_AVAILABLE to Tone.PLAIN
            else -> SAVED to Tone.GOOD
        }
        // The region job's box also while its download runs (no pack and no record yet), so Show on map has it.
        val bounds = pack?.bounds ?: newest?.area?.bounds?.toList() ?: i.regionJob?.takeIf { it.name == p }?.bounds
        val detail = ArrayList<String>()
        if (pack != null) detail += if (pack.hasVector && pack.hasDem) HOLDS_ALL else if (pack.hasVector) HOLDS_VECTOR else HOLDS_TERRAIN
        detail += NEVER_CLEARED
        if (pack?.name == i.active && pack != null) detail += STARTS_HERE
        val zooms = if (pack?.minZoom != null && pack.maxZoom != null) "z${pack.minZoom}-${pack.maxZoom}" else newest?.area?.let { zoomText(it) }
        zooms?.let { detail += "Zooms $it" }
        bounds?.let { detail += boundsLine(it) }
        if (pack != null && pack.attribution.isNotEmpty()) detail += pack.attribution
        newest?.source?.let { detail += "From $it" }
        if (removal != null) detail += removingLine(removal.done, removal.total)
        job?.let { j ->
            j.sentence?.let { detail += it }
            if (j.word == DownloadStatus.WORD_STOPPED) j.error?.let { detail += it }
            if (j.bytesDone > 0 || j.bytesTotal != null) detail += "${sizeText(j.bytesDone)} of ${j.bytesTotal?.let(::sizeText) ?: "?"}"
            if (pack != null && (j.update || j.graphOnly)) detail += REMOVE_STOPS_ONLY
        }
        region?.let { g -> g.sentence?.let { detail += it }; if (g.state == "failed") g.error?.let { detail += it } }
        pack?.errors?.let { detail += it }
        val actions = ArrayList<String>()
        if (removal == null) {
            if (bounds != null) actions += SHOW_ON_MAP
            if (pack != null && pack.usable && p != i.active && p !in i.off) actions += START_HERE // T342: not while off
            job?.actions?.forEach { a -> if (a != DownloadStatus.Action.REMOVE.label && a !in actions) actions += a }
            region?.actions?.forEach { a -> if (a != DownloadStatus.Action.REMOVE.label && a !in actions) actions += a }
            if (update && job == null && pack != null) actions += UPDATE
            actions += EDIT_SHAPE // T575: refused with a sentence
            actions += REMOVE
        }
        val sortAt = listOfNotNull(newest?.createdAt, pack?.modifiedAt, job?.createdAt, region?.startedAt, removal?.record?.createdAt).maxOrNull() ?: 0L
        val bytes = pack?.bytes ?: job?.let { it.bytesTotal ?: it.bytesDone } ?: newest?.bytes ?: removal?.record?.bytes ?: 0L
        val off = if (usable && removal == null) p in i.off else null // T342: a switch on a map on the phone that opens
        // T366: a pack by its archives (its metadata), else by the newest record naming it; off as its switch says
        val level = when {
            pack != null && (pack.vectorMaxZoom != null || pack.demMaxZoom != null) -> DetailOutline.levelOf(pack.vectorMaxZoom, pack.demMaxZoom, off == true)
            newest != null -> recordLevel(newest).let { if (off == true) DetailOutline.Level.OFF else it }
            else -> null
        }
        return Row(PACK + p, newest?.name ?: removal?.record?.name ?: p, bytes, state, tone, detail, actions, bounds, p, newest?.id, sortAt, off, level)
    }

    /** [roads]: of a country's roads, whose line has no share: the user never drew its ground. */
    private fun areaRow(r: Areas.Record, i: Inputs, roads: Boolean = false): Row {
        if (peakRecord(r)) return peakRow(r, i.units, i.peakBytes[r.id]) // T421; T421b: sized by its pins
        i.roads[r.id]?.let { return roadsRow(r, i, it) } // T434
        val job = i.areaJob?.takeIf { it.id == r.id && it.running }
        val queued = job == null && r.id in i.areaQueued // T406
        val counting = r.id in i.counting && r.opaque == null // T618
        val cut = queued && r.id in i.areaCut // T573a
        // T573a: the blocks say what is newer at the source, where they can, and what is not here
        val stands = i.standings[r.id]
        val blocks = stands?.takeIf { it.speaks }
        val olderFrom = if (counting && job == null) null else if (blocks?.newerIn == null) i.older[r.id] else if (blocks.newer > 0) i.older[r.id] ?: false else null
        // T573c: the trips it is there for, if it is not the user's own; it waits while each of them does
        val trips = i.ofTrips[r.id].orEmpty()
        val tripsWait = trips.isNotEmpty() && i.queued.containsAll(trips)
        val someMissing = blocks != null && blocks.lacking > 0 && olderFrom == null && job == null && !queued && r.error == null && !tripsWait
        // T573a: a line left on a finished area by an Update that stopped: past once its blocks have all of it
        val left = blocks != null && r.state == "done" && (blocks.newer > 0 || blocks.lacking > 0 || blocks.newerIn == null)
        val past = blocks != null && r.state == "done" && !left
        // T573b: what of an unfinished area is here: its tiles wherever they lie, so the same before they are moved into blocks and after; no other count
        // takes its place while it is not known
        val here = i.coverage[r.id]?.let { if (job?.wasDone == false) further(it, job.saved) else it } // T618: and as far as its download is by now
        val saved = savedShare(here)
        val back = stands?.heldBack?.takeIf { it > 0 && r.opaque == null && job == null && !queued }
        val lowering = i.lowerings.firstOrNull { it.isOf(r.id) } // T386
        val raise = r.raise?.takeIf { r.opaque == null } // T386
        // T413: only its elevation is behind (its vector tiles held), so an earlier whole-area run's stop and its reason are past
        val behind = r.id in i.elevationBehind && raise == null && r.opaque == null && olderFrom != null
        val percent = job?.let { if (counting) it.saved?.takeIf { _ -> !it.wasDone }?.times(100) else updatePercent(it, stands, here) } // T618: before the area is counted only what its download counted of the same tiles
        val (state, tone) = when {
            r.opaque != null && Areas.detailsLost(r) -> SAVED to Tone.PLAIN // T444c: a stub adopted after the store was lost keeps its tiles
            r.opaque != null -> NEEDS_NEWER to Tone.BAD
            lowering != null -> (if (lowering.detailOnly) REDETAILING else RESHAPING) to Tone.BUSY // T386, T575
            job != null && raise != null -> percentWord(ADDING_DETAIL, job.percent) to Tone.BUSY // T386
            raise != null && (r.state == "pending" || r.state == "downloading") -> WAITING to Tone.BUSY // T386
            raise != null -> if (r.pinned) SAVED to Tone.GOOD else MAY_BE_CLEARED to Tone.PLAIN // T386: its old detail is whole
            // T573b: the rest of an unfinished area is no update, unless its source has newer; T618: nor as its record says already that it is done
            job != null -> percentWord(if (job.isNew || !job.wasDone && (r.state == "downloading" || r.state == "done") && olderFrom == null) DOWNLOADING else UPDATING, percent) to Tone.BUSY
            queued -> (if (r.state == "done" || behind) UPDATE_QUEUED else if (counting) COUNTING else WAITING) to Tone.BUSY // T406: an update waits; a Retry waits; T413
            behind -> UPDATE_AVAILABLE to Tone.PLAIN // T413: not "Download stopped" over a refusal its Update no longer meets
            r.state == "pending" || r.state == "downloading" || tripsWait -> WAITING to Tone.BUSY
            counting -> COUNTING to Tone.PLAIN // T618
            capWaits(r) -> saved to Tone.PLAIN // T464: stopped at the 50 MB, not failed: its tap continues it
            back != null && r.state == "partial" && failedLine(r.error) -> saved to (if (r.autoResume?.stopped != null) Tone.BAD else Tone.BUSY) // T573b
            r.error != null && left -> UPDATE_AVAILABLE to Tone.PLAIN // T573a: nothing of it is lost
            r.state in FAILED_RECORD || (r.error != null && !past) -> STOPPED to Tone.BAD
            r.state == "partial" -> saved to Tone.BUSY
            r.state != "done" -> STOPPED to Tone.BAD // a state this build does not write
            i.routeBuilds[r.id]?.state.let { it == "running" || it == "paused" } -> BUILDING to Tone.BUSY // T473: its route network builds
            olderFrom != null -> UPDATE_AVAILABLE to Tone.PLAIN
            r.pinned -> SAVED to Tone.GOOD
            else -> MAY_BE_CLEARED to Tone.PLAIN
        }
        // T576: the same cases for the closed row, in the reader's words
        val line = when {
            r.opaque != null -> if (Areas.detailsLost(r)) DETAILS_UNREAD else NEEDS_NEWER
            lowering != null || queued -> if (state == COUNTING) INDEXING_LINE else state // T618
            raise != null -> if (job != null) percentLine(MAP_READY_ADDING, job.percent) else if (state == WAITING) WAITING else DETAIL_NOT_ADDED
            job != null -> percentLine(if (state.startsWith(UPDATING)) UPDATING else DOWNLOADING, percent)
            behind && back == null -> UPDATE_AVAILABLE
            r.state == "pending" || r.state == "downloading" || tripsWait -> WAITING
            state == COUNTING -> INDEXING_LINE // T618
            capWaits(r) -> stopLine(r.error, update = false) ?: "${if (here == null || roads) NOT_FINISHED else saved}, $FOR_MORE"
            back != null && failedLine(r.error) -> heldBackLine(back)
            r.error != null && left -> stopLine(r.error, update = true) ?: UPDATE_AVAILABLE
            r.state in FAILED_RECORD || r.state == "partial" || r.error != null && !past -> stopLine(r.error, update = r.state == "done")
                ?: if (r.error == RESUME_INTERRUPTED || r.error == RESUME_PAUSED || r.error == null && (r.state == "partial" || r.state == "cancelled")) pausedLine(here.takeUnless { roads }) else STOPPED
            state == SAVED -> if (someMissing) SOME_NOT_HERE else if (r.id in i.uncounted) DETAILS_UNREAD else null // T618
            else -> state
        }
        val detail = ArrayList<String>()
        val actions = ArrayList<String>()
        if (r.opaque != null) {
            if (Areas.detailsLost(r)) detail += Areas.DETAILS_LOST // T444c
            else { detail += NeedsNewerApp.USER_SENTENCE; detail += r.opaque.reason }
            detail += areaDetailLines(r.area)
            actions += SHOW_ON_MAP
            actions += EDIT_SHAPE // T575: refused with a sentence that says what to do
            actions += REMOVE
        } else {
            detail += if (io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area)) HOLDS_MAIN_ROADS else if (r.id in i.routesNearEnds) HOLDS_TILES_NEAR_ENDS else HOLDS_TILES // T432; T449
            val build = i.routeBuilds[r.id]?.takeIf { job == null && r.state == "done" } // T473; T478: every held area's "Routes: ..." line
            build?.let { detail += routeBuildLine(it) }
            detail += if (r.pinned) IN_BUDGET else CLEARED_FIRST
            shapeLine(r, i.units, trips.isNotEmpty())?.let { detail += it }
            detail += areaDetailLines(r.heldArea) // T386: the zooms it holds whole
            // T386: a change under way or waiting; a trip's corridor says why its detail cannot be changed.
            lowering?.let { detail += loweringLine(it, i.indexing) }
            raise?.let { detail += raiseLine(r, job != null, i.raiseBytes[r.id]) }
            if (trips.isNotEmpty()) { detail += TRIP_HELD; detail += TRIP_DETAIL_LINE } // T576: no longer on the closed row
            val share = blocks?.let { b -> b.share?.let { if (b.lacking > 0) minOf(floor(it * 100) / 100, 0.99) else it } } // T573a: never 100% of what lacks
                ?: here?.let { if (r.state == "done") it else minOf(floor(it * 100) / 100, 0.99) } // T573b: as its word says
            // T619: a finished area is as large as it is; of another the size of all of it, once that is known
            val planned = if (r.state == "done" || counting) null else if (job == null && stands != null) r.bytes + stands.bytesLeft else r.estimateBytes
            detail += "${sizeText(r.bytes)} downloaded" + (planned?.let { " (about ${sizeText(it)} planned)" } ?: "") +
                (share?.let { String.format(Locale.US, " · %.0f%% on this phone", it * 100) } ?: if (i.indexing || counting) " · $INDEXING_LINE" else "") // T242, T618
            r.source?.let { detail += "From $it" }
            olderFrom?.takeIf { job == null && !queued }?.let { detail += if (it) OTHER_SOURCE_NOTE else OLDER_NOTE } // T406: not while it updates
            if (someMissing && back == null) detail += SOME_MISSING // T573a
            refreshingLine(placesOf(stands, job), job)?.let { detail += it } // T443c
            val days = refreshDaysOf(r, i, olderFrom, job, queued) // T443d
            days?.let { detail += RefreshCount.daysLine(it) }
            // T406, T413: a start that waits says why only if it is refused at its turn; for an area behind only in its elevation, the
            // stop of an earlier whole-area run is past (its cap refusal, its pause or failures), while a refusal of the Update shows
            // T573b: on the public map source, what the rest takes in taps, in place of why it stopped
            val taps = stands?.taps?.takeIf { it > 0 && i.public && !queued && !behind && job == null && capWaits(r) }
            taps?.let { detail += tapsLine(it); detail += PER_TAP }
            r.error?.takeIf { taps == null && state != COUNTING && !(back != null && failedLine(it)) }?.takeIf { (cut || !queued && !past) && !(behind && blocks == null && pastRunStop(r)) }
                ?.let { detail += if (capWaits(r) && it.startsWith(CAP_STOP_PREFIX)) capContinueLine(CONTINUE) else it } // T464: the line names the row's button
            back?.let { detail += heldBackLine(it) } // T573b
            if (queued && r.id in i.tidying) detail += QUEUED_FOR_TIDYING // T573a
            else if (queued && i.indexing) detail += QUEUED_FOR_COUNT // T416: why a start waits that no other download holds up
            i.trouble?.takeIf { queued }?.let { detail += it } // T573a
            (if (cut) goesOnLine(i.opensAt ?: 0L, i.now, i.byItself, i.stopped, r.autoResume?.foregroundRefusedAt != null) else resumeLine(r, i.now, i.byItself, i.opensAt, i.stopped))?.let { detail += it } // T508, T573a
            if (stopsOnly(r, job, queued)) detail += REMOVE_STOPS_ONLY // T406
            val failed = state == STOPPED || state == saved
            actions += SHOW_ON_MAP
            if (cut) actions += UPDATE_NOW // T573a: at once, not when the back-off ends
            if (job == null && lowering == null && !queued) {
                actions += if (r.pinned) ALLOW_CLEARING else KEEP
                // T386: a raise that waits or stopped is started again by Start (Retry, Update and Download again are the whole area's)
                if (raise != null) { if (state != WAITING) actions += START } // a raise just started reads Waiting until its job shows
                else if (counting) Unit // T618: which it is, the count says
                else if (capWaits(r) && !behind) actions += CONTINUE // T464 (ADR 0074's amendment): the tap continues it from its cursor
                else actions += if (failed) RETRY else if (days != null) UPDATE_NOW else if (back != null) RETRY else if (olderFrom != null || someMissing || state == UPDATE_AVAILABLE) UPDATE else DOWNLOAD_AGAIN // T443d: Update now
                if (failed && raise == null) actions += DISMISS
                if (build?.state == "cancelled") actions += BUILD_ROUTES // T473
                actions += RENAME
            }
            actions += EDIT_SHAPE // T575: also while it downloads, and where it is refused with a sentence
            actions += REMOVE
        }
        return Row(AREA + r.id, r.name, r.bytes, state, tone, detail, actions, r.area.bounds.toList(), null, r.id, r.createdAt, stateLine = line, level = recordLevel(r).takeUnless { io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.heldArea) }) // T449: no map level, as a roads row
    }

    /**
     * T573a: the percent of [job]'s Update of a finished area by its blocks: what it does not have to fetch is done from the beginning, so 3
     * of 100 blocks newer begins at 97%. T573b: an unfinished area's is its share [here], which its row says before and after. The download's
     * own where nobody has counted that or can say what the source has.
     * T618: [s] and [here] are counted anew only now and then while tiles come ([CountPace]), so the download's own count of the very same goes before them
     * once it is further: the figure moves with the download and does not fall back when the area is counted. Pure.
     */
    fun updatePercent(job: AreaJob, s: AreaStanding?, here: Double? = null): Double? = when {
        job.wasDone -> further(if (s?.newerIn != null) s.percentDone else null, job.percent)
        else -> further(here, job.saved)?.let { it * 100 } ?: job.percent
    }

    private fun further(a: Double?, b: Double?): Double? = if (a == null || b == null) a ?: b else maxOf(a, b)

    /** T573a: the places [refreshingLine] counts: the blocks, where they decide the row or a finished area's Update runs; else none. Pure. */
    fun placesOf(s: AreaStanding?, job: AreaJob?): io.github.jasondorjeshort.dystopo.areas.CurrentCells? = when {
        s?.newerIn == null || !(s.speaks || job?.wasDone == true) -> null
        s.newer == 0 && job == null -> null
        else -> io.github.jasondorjeshort.dystopo.areas.CurrentCells(s.blocks - s.newer - s.missing, s.blocks)
    }

    // T443c
    /** T443c (ADR 0060: "an area may hold two versions while it refreshes and its card says"): "12 of 40 places current". */
    fun placesCurrentLine(current: Int, cells: Int): String = "$current of $cells places current"

    /**
     * T443c: the line of an area that holds two versions while it refreshes ([placesCurrentLine]): some places current and some not,
     * or an Update running (not a first download); none when every place is current or none is with nothing running. Pure.
     */
    fun refreshingLine(c: io.github.jasondorjeshort.dystopo.areas.CurrentCells?, job: AreaJob?): String? {
        if (c == null || c.cells <= 0 || c.current >= c.cells) return null
        if (c.current == 0 && (job == null || job.isNew)) return null
        return placesCurrentLine(c.current, c.cells)
    }
    // end T443c

    // T443d
    /**
     * T443d: the days [r]'s automatic refresh still needs when some of it waits for a later day ([Inputs.refreshDays], 2 or more), while
     * the row is behind its source or its refresh runs; null otherwise (no line, no Update now). Pure.
     */
    fun refreshDaysOf(r: Areas.Record, i: Inputs, olderFrom: Boolean?, job: AreaJob?, queued: Boolean): Int? {
        val n = i.refreshDays[r.id]?.takeIf { it >= 2 } ?: return null
        if (r.opaque != null || queued || (job == null && (r.state != "done" || olderFrom == null))) return null
        return n
    }
    // end T443d

    /**
     * T413: [r]'s error is the stop of an earlier run of the whole area, which no longer applies once only its elevation is behind:
     * a cap refusal (the resumes stopped for the cap) or a run's own line (interrupted, stalled, paused, kept failing, stopped at the
     * cap's 50 MB, tiles that could not be fetched). A refusal of the Update itself (the budget, no source) is not one. Pure, tested.
     */
    fun pastRunStop(r: Areas.Record): Boolean {
        val e = r.error ?: return false
        return r.autoResume?.stopped == AutoResume.STOP_CAP || e in RUN_STOP_LINES || e.startsWith(CAP_STOP_PREFIX) || FAILED_TILES.matches(e) // T464: every 50 MB line
    }

    private val RUN_STOP_LINES get() = setOf(RESUME_INTERRUPTED, RESUME_STALLED, PHONE_FULL, RESUME_PAUSED, RESUME_STOPPED, UPDATE_STOPPED, CAP_STOPPED, capStoppedLine(lessHelps = false))
    private val FAILED_TILES = Regex("""^\d+ tiles? could not be fetched\.$""")

    /**
     * T406: an area row's Remove only stops its download, as a pack's update: a download again of an area on the phone (Update,
     * Download again, Retry) running or queued. A stopped update of a whole area reads Update available (or Saved) again.
     */
    private fun stopsOnly(r: Areas.Record, job: AreaJob?, queued: Boolean): Boolean =
        r.opaque == null && r.raise == null && (queued || (job != null && !job.isNew))

    /** T366: a record's level by its area's zooms (the elevation to its own cap, else to the map's). T386: the zooms it holds whole. */
    fun recordLevel(r: Areas.Record): DetailOutline.Level = r.heldArea.let { a -> DetailOutline.levelOf(a.maxZoom, a.demMaxZoom ?: a.maxZoom) }

    // T386
    /** T386: the line of a change that frees tiles: "Counting the map tiles" while the cache's index is walked, then "Freeing: 1,200 of 4,000 tiles". */
    fun loweringLine(x: Areas.Lowering, indexing: Boolean): String = when {
        x.total != null && x.total > 0 -> String.format(Locale.US, "Freeing: %,d of %,d %s", x.done, x.total, if (x.total == 1) "tile" else "tiles")
        indexing -> INDEXING_LINE
        x.detailOnly -> "Saving the new detail" // T575
        else -> "Saving the new shape"
    }

    /**
     * T386: a raise's line: "Full detail waits: about 160 MB to download" (Later, or stopped), "Adding Full detail" while it
     * downloads, "Adding Full detail: part downloaded" when it was cut short (it goes on by itself, [resumeLine]).
     */
    fun raiseLine(r: Areas.Record, running: Boolean, addedBytes: Long?): String {
        val label = detailLabel(r.area)
        return when {
            running || r.state == "downloading" -> "Adding $label"
            r.raise?.deferred == true -> "$label waits" + (addedBytes?.takeIf { it > 0 }?.let { ": about ${sizeText(it)} to download" } ?: "")
            else -> "Adding $label: part downloaded"
        }
    }
    // end T386

    private fun removingAreaRow(x: Areas.Removal, i: Inputs): Row = if (peakRecord(x.record)) // T421: in its section, by its title
        Row(AREA + x.record.id, OnlinePeaks.titleOf(x.record.name), x.record.bytes, removingWord(x), Tone.BUSY, listOf(removingLine(x.done, x.total)), emptyList(), x.record.area.bounds.toList(), null, x.record.id, x.record.createdAt, section = Section.APP, stateLine = removingLineOf(x))
        else if (x.record.id in i.roads) Row(AREA + x.record.id, roadsTitle(i.roads.getValue(x.record.id)), x.record.bytes, removingWord(x), Tone.BUSY, listOf(removingLine(x.done, x.total)), emptyList(), x.record.area.bounds.toList(), null, x.record.id, x.record.createdAt, section = Section.APP, stateLine = removingLineOf(x)) // T434
        else Row(AREA + x.record.id, x.record.name, x.record.bytes, removingWord(x), Tone.BUSY, listOf(removingLine(x.done, x.total)), emptyList(), x.record.area.bounds.toList(), null, x.record.id, x.record.createdAt, level = recordLevel(x.record), stateLine = removingLineOf(x))

    /** T576: "Removing", or "Removing: 30%" once the tiles are counted. */
    private fun removingLineOf(x: Areas.Removal): String = percentLine(REMOVING, x.total?.takeIf { it > 0 }?.let { x.done * 100.0 / it })

    /** T421: [r] keeps a sky view's online read (T403): listed in the app's section. */
    private fun peakRecord(r: Areas.Record): Boolean = OnlinePeaks.isPeakRecord(r)

    /**
     * T421 (ADR 0075): a sky view's kept read: titled by the view ([OnlinePeaks.titleOf]), its lines what it holds (names, never
     * "elevation to z0"), that it counts in the budget, its disc, its size, its source and why it is kept; Saved; Show on map and
     * Remove (Remove as before T421: its record and its tiles). No level swatch: it is no map.
     */
    private fun peakRow(r: Areas.Record, units: ContourUnits, held: Long? = null): Row {
        val bytes = held ?: r.bytes // T421b: what its pins hold, so the rows add up to the budget
        val detail = arrayListOf(OnlinePeaks.holdsLine(r.area.minZoom), IN_BUDGET)
        shapeLine(r, units, ofTrip = false)?.let { detail += it }
        detail += "${sizeText(bytes)} on this phone"
        r.source?.let { detail += "From $it" }
        detail += OnlinePeaks.KEPT_LINE
        return Row(AREA + r.id, OnlinePeaks.titleOf(r.name), bytes, SAVED, Tone.GOOD, detail, listOf(SHOW_ON_MAP, REMOVE), r.area.bounds.toList(), null, r.id, r.createdAt, section = Section.APP, stateLine = null)
    }

    /** "Removing", or "Removing 30%" once the tiles are counted (T221). */
    fun removingWord(x: Areas.Removal): String = x.total?.takeIf { it > 0 }?.let { percentWord(REMOVING, x.done * 100.0 / it) } ?: REMOVING

    /** A download's word: T222's paused, waiting and stopped readings, else by its kind with the percent. */
    fun jobWord(j: Job): Pair<String, Tone> = when {
        j.word == DownloadStatus.WORD_PAUSED || j.state == "paused" -> percentWord(PAUSED, j.percent, at = true) to Tone.BUSY
        j.state == "queued" -> (if (j.update) UPDATE_QUEUED else WAITING) to Tone.BUSY // T406
        j.state == "failed" || j.word == DownloadStatus.WORD_STOPPED -> STOPPED to Tone.BAD
        j.graphOnly -> FETCHING_TRAILS to Tone.BUSY
        else -> percentWord(if (j.update) UPDATING else DOWNLOADING, j.percent) to Tone.BUSY
    }

    /** The region job's word while it has no download of its own (its build, or a stop before the download). */
    fun regionWord(g: RegionJob): Pair<String, Tone> = when (g.state) {
        "building" -> BUILDING to Tone.BUSY
        "paused" -> percentWord(PAUSED, g.percent, at = true) to Tone.BUSY
        "downloading" -> percentWord(DOWNLOADING, g.percent) to Tone.BUSY
        else -> STOPPED to Tone.BAD
    }

    /** "Downloading 40%", "Paused at 40%"; the word alone when the percent is not known. Never 100% before the end. */
    fun percentWord(word: String, percent: Double?, at: Boolean = false): String =
        percent?.let { "$word ${if (at) "at " else ""}${floor(it).toInt().coerceIn(0, 99)}%" } ?: word

    /**
     * What Remove does to a row, step by step (the join table's last column): [records] removed through [Areas.remove] (an area
     * row's through [TripCorridors.userRemove], [tripRemove]), then [deletePack] ([io.github.jasondorjeshort.dystopo.app.packs.PackManager.delete],
     * which cancels the download), or only [cancelJob] for an update or a trail-network fetch of a pack that stays;
     * [cancelRegion] stops the region job's build, [dismissRegion] clears its line.
     */
    data class RemovePlan(
        val records: List<String> = emptyList(), val tripRemove: String? = null, val deletePack: String? = null, val cancelJob: String? = null,
        val cancelRegion: Boolean = false, val dismissRegion: String? = null,
        /** T406: an area's update stopped (its running download cancelled, or its place in the queue dropped); the area stays. */
        val cancelArea: String? = null,
    )

    /** T576: whether [row]'s Remove asks first, with what it frees: an area's, not the stop of its update, nor a pack's. */
    fun asksBeforeRemove(row: Row): Boolean = row.recordId != null && row.pack == null && REMOVE in row.actions && REMOVE_STOPS_ONLY !in row.detail

    /** [row]'s Remove under [i]; null when the row offers none (a removal under way). */
    fun removePlan(row: Row, i: Inputs): RemovePlan? {
        if (REMOVE !in row.actions) return null
        val p = row.pack ?: return if (REMOVE_STOPS_ONLY in row.detail && row.recordId != null) RemovePlan(cancelArea = row.recordId) else RemovePlan(tripRemove = row.recordId) // T406
        val pack = i.packs.firstOrNull { it.name == p }
        val job = i.jobs.firstOrNull { it.name == p && it.shown }
        if (pack != null && job != null && (job.update || job.graphOnly)) return RemovePlan(cancelJob = p)
        val region = i.regionJob?.takeIf { it.name == p && it.shown }
        return RemovePlan(
            records = i.records.filter { it.pack == p && it.opaque == null }.map { it.id },
            deletePack = p.takeIf { pack != null || job != null },
            cancelRegion = region != null && (region.state == "building" || region.state == "downloading" || region.state == "paused"),
            dismissRegion = p.takeIf { region != null },
        )
    }

    /** An area row's shape: a disc by its radius, a corridor by its length and width, a polygon by its area; nothing for a box. */
    private fun shapeLine(r: Areas.Record, units: ContourUnits, ofTrip: Boolean): String? = when (val s = r.area.shape) {
        is AreaShape.Corridor -> if (s.points.size == 1 && !ofTrip) discLine(s.bufferM, units)
            else corridorLine(r.area.lengthM, if (ofTrip) TripCorridor.widthOf(s.bufferM).toDouble() else s.bufferM, units, trip = ofTrip)
        is AreaShape.Polygon -> polygonLine(PolygonRings.areaM2(s.rings), units)
        else -> null
    }

    private fun boundsLine(b: List<Double>): String = String.format(Locale.US, "Bounds %.2f, %.2f to %.2f, %.2f", b[1], b[0], b[3], b[2])

    /** A row's size: "3.4 MB", "212 MB", "1.2 GB", "48 kB". */
    /** T434: a roads offer's line under its title. */
    fun roadsOfferSize(bytes: Long): String = "About ${aboutSize(bytes)} to get"

    fun sizeText(bytes: Long): String = if (bytes < 1_048_576) String.format(Locale.US, "%d kB", bytes / 1024) else DownloadStatus.sizeText(bytes)
}

