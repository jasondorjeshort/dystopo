package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.areas.AreaDetail as D // T386
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.packs.CatalogStatus
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockNeed
import io.github.jasondorjeshort.dystopo.areas.BlockState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * T234 (ADR 0056, B1a): the one list's join and state words ([OfflineMapList]), total over proposal 0056's two tables. Every way
 * a map arrives (imported, from the catalog, from a link, from a nearby phone, a region download, a drawn area, a disc, a
 * corridor, a trip's corridor, a record this build cannot read) is crossed with every pack state, download, region job, record
 * state, error, pin, catalog status, removal, older version, queue and tile download; each input must give one row per map with
 * one word, the word the tables' first matching line names, and the Remove the join table's last column names. A failure prints
 * the input ([Case]) and the rows it gave. Public places only (Rainier).
 */
class OfflineMapListTest {
    private val box = AreaOfInterest(AreaShape.Box(-121.9, 46.7, -121.5, 46.95), 8, 14, "Rainier")
    private val disc = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356)), 5000.0), 8, 15, "Paradise")
    private val corridor = AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.7859, -121.7356), AreaPoint(46.8526, -121.7604)), 500.0), 8, 15, "Muir")
    private val polygon = AreaOfInterest(
        AreaShape.Polygon(listOf(listOf(AreaPoint(46.80, -121.80), AreaPoint(46.80, -121.70), AreaPoint(46.90, -121.70), AreaPoint(46.90, -121.80)))), 8, 15, "Drawn",
    )

    enum class Source(val pack: Boolean, val record: Boolean) {
        IMPORT(true, false), CATALOG(true, false), LINK(true, false), PEER(true, true), REGION(true, true),
        DRAWN(false, true), DISC(false, true), CORRIDOR(false, true), TRIP(false, true), OPAQUE(false, true),
    }

    enum class PackState { ABSENT, USABLE, INCOMPLETE, VECTOR_ONLY, TERRAIN_ONLY }
    enum class JobKind { NONE, QUEUED, RUNNING, PAUSED, FAILED, UPDATE_QUEUED, UPDATE_RUNNING, UPDATE_FAILED, GRAPH_RUNNING, GRAPH_FAILED, DONE }
    enum class RegionKind { NONE, BUILDING, DOWNLOADING, PAUSED, FAILED, IDLE, DONE }
    enum class Removal { NONE, COUNTING, PART }
    enum class AreaJobKind { NONE, NEW, AGAIN, ENDING, FINISHED }

    /** One input: one map, as [source] says, in every state the code can give it. */
    data class Case(
        val source: Source, val pack: PackState = PackState.ABSENT, val job: JobKind = JobKind.NONE, val region: RegionKind = RegionKind.NONE,
        val catalog: CatalogStatus? = null, val removal: Removal = Removal.NONE, val removing: Boolean = false,
        val state: String = "done", val error: Boolean = false, val pinned: Boolean = true, val twoRecords: Boolean = false,
        val older: Boolean? = null, val queued: Boolean = false, val areaJob: AreaJobKind = AreaJobKind.NONE,
        /** T406: the record waits behind another area's download ([AreaDownload.queued]). */
        val areaQueued: Boolean = false,
    )

    private val p = "rainier"
    private val recordStates = listOf("pending", "downloading", "done", "failed", "cancelled", "partial", "refused", "unknown")

    private fun inputs(c: Case): L.Inputs {
        val packs = when (c.pack) {
            PackState.ABSENT -> emptyList()
            PackState.USABLE -> listOf(L.Pack(p, 9_000_000, usable = true, hasDem = true, hasVector = true, bounds = listOf(-121.9, 46.7, -121.5, 46.95), minZoom = 8, maxZoom = 14, modifiedAt = 5))
            PackState.INCOMPLETE -> listOf(L.Pack(p, 1_000, usable = false, hasDem = true, hasVector = true, modifiedAt = 5))
            PackState.VECTOR_ONLY -> listOf(L.Pack(p, 2_000_000, usable = false, hasDem = false, hasVector = true, modifiedAt = 5))
            PackState.TERRAIN_ONLY -> listOf(L.Pack(p, 3_000_000, usable = true, hasDem = true, hasVector = false, modifiedAt = 5))
        }
        fun job(state: String, word: String, update: Boolean = false, graph: Boolean = false) =
            L.Job(p, state, word, percent = 40.0, update = update, graphOnly = graph, actions = if (state == "failed") listOf("Retry", "Remove") else if (state == "paused") listOf("Resume now", "Remove") else emptyList(), bytesDone = 4, bytesTotal = 10, createdAt = 7)
        val jobs = when (c.job) {
            JobKind.NONE -> emptyList()
            JobKind.QUEUED -> listOf(job("queued", "waiting"))
            JobKind.RUNNING -> listOf(job("running", "downloading"))
            JobKind.PAUSED -> listOf(job("paused", "paused"))
            JobKind.FAILED -> listOf(job("failed", "stopped"))
            JobKind.UPDATE_QUEUED -> listOf(job("queued", "waiting", update = true)) // T406
            JobKind.UPDATE_RUNNING -> listOf(job("running", "downloading", update = true))
            JobKind.UPDATE_FAILED -> listOf(job("failed", "stopped", update = true))
            JobKind.GRAPH_RUNNING -> listOf(job("running", "downloading", graph = true))
            JobKind.GRAPH_FAILED -> listOf(job("failed", "stopped", graph = true))
            JobKind.DONE -> listOf(job("done", "done"))
        }
        val region = when (c.region) {
            RegionKind.NONE -> null
            else -> L.RegionJob(p, c.region.name.lowercase(), percent = 30.0, actions = if (c.region == RegionKind.FAILED) listOf("Retry", "Remove") else emptyList(), bounds = listOf(-121.9, 46.7, -121.5, 46.95))
        }
        val area = when (c.source) { Source.DISC -> disc; Source.CORRIDOR, Source.TRIP -> corridor; Source.DRAWN -> polygon; else -> box }
        val records = ArrayList<Areas.Record>()
        if (c.source.record) {
            val packName = if (c.source.pack || c.source == Source.OPAQUE) p else null
            records += Areas.Record(
                id = "a0001", name = "Rainier map", area = area, createdAt = 3, pinned = c.pinned, state = c.state, pack = packName,
                source = if (c.source == Source.PEER) "peer://192.0.2.1:8687" else "sources", tripId = if (c.source == Source.TRIP) "t1" else null,
                error = if (c.error) "the connection dropped" else null, opaque = if (c.source == Source.OPAQUE) Areas.Record.Opaque(mapOf("id" to "a0001"), "a newer kind") else null,
            )
            if (c.twoRecords) records += records[0].copy(id = "a0002", name = "Rainier again", createdAt = 4)
        }
        val removals = ArrayList<Areas.Removal>()
        if (c.removal != Removal.NONE && records.isNotEmpty()) {
            val gone = records.removeAt(records.lastIndex)
            removals += Areas.Removal(gone, 9, done = if (c.removal == Removal.PART) 30 else 0, total = if (c.removal == Removal.PART) 100 else null)
        }
        val areaJob = when (c.areaJob) {
            AreaJobKind.NONE -> null
            AreaJobKind.NEW -> L.AreaJob("a0001", true, 40.0, isNew = true)
            AreaJobKind.AGAIN -> L.AreaJob("a0001", true, 40.0, isNew = false, wasDone = c.state == "done")
            AreaJobKind.ENDING -> L.AreaJob("a0001", true, 40.0, isNew = false) // T618: the rest of an unfinished area, which its record may call done already
            AreaJobKind.FINISHED -> L.AreaJob("a0001", false, 100.0)
        }
        val rowIds = buildSet { if (c.removing) { add(L.PACK + p); add(L.AREA + "a0001") } }
        return L.Inputs(
            packs = packs, records = records, removals = removals, jobs = jobs, regionJob = region, areaJob = areaJob,
            queued = if (c.queued) setOf("t1") else emptySet(), catalog = c.catalog?.let { mapOf(p to it) }.orEmpty(),
            older = c.older?.let { mapOf("a0001" to it) }.orEmpty(), active = null, removing = rowIds,
            areaQueued = if (c.areaQueued) setOf("a0001") else emptySet(),
        )
    }

    // --- the tables, as the proposal words them, each line a condition in order: the expected word is the first that holds ---

    private fun jobShown(j: L.Job) = if (j.graphOnly) j.state == "queued" || j.state == "running" else j.state in setOf("queued", "running", "paused", "failed")

    /** The state-word table for a pack row (`pack:P`). */
    private fun packWord(i: L.Inputs): String? {
        val pack = i.packs.firstOrNull()
        val job = i.jobs.firstOrNull { jobShown(it) }
        val region = i.regionJob?.takeIf { it.state in setOf("building", "downloading", "paused", "failed") && job == null }
        val table = listOf<Pair<String, () -> Boolean>>(
            "Removing 30%" to { i.removals.any { it.record.pack == p && it.total == 100 } },
            "Removing" to { i.removals.any { it.record.pack == p } || L.PACK + p in i.removing },
            "Fetching the trail network" to { job?.graphOnly == true && job.state == "running" },
            "Updating 40%" to { job?.update == true && job.state == "running" },
            "Downloading 40%" to { job != null && job.state == "running" },
            "Building" to { region?.state == "building" },
            "Downloading 30%" to { region?.state == "downloading" },
            "Paused at 40%" to { job?.state == "paused" },
            "Paused at 30%" to { region?.state == "paused" },
            "Update queued" to { job?.state == "queued" && job.update }, // T406
            "Waiting" to { job?.state == "queued" },
            "Download stopped" to { job?.state == "failed" || region?.state == "failed" },
            "Not on this phone" to { pack == null },
            "Incomplete" to { pack != null && !pack.usable && !(pack.hasVector && !pack.hasDem) },
            "Update available" to { i.catalog[p] == CatalogStatus.UPDATE },
            "Saved" to { pack != null },
        )
        return table.firstOrNull { it.second() }?.first
    }

    /** The state-word table for an area row (`area:<id>`). */
    private fun areaWord(r: Areas.Record?, removal: Areas.Removal?, i: L.Inputs): String? {
        val table = listOf<Pair<String, () -> Boolean>>(
            "Removing 30%" to { removal?.total == 100 },
            "Removing" to { removal != null || L.AREA + "a0001" in i.removing },
            "Needs a newer app" to { r!!.opaque != null },
            "Downloading 40%" to { i.areaJob?.running == true && i.areaJob.isNew },
            "Downloading 40%" to { i.areaJob?.running == true && !i.areaJob.wasDone && r!!.state in setOf("downloading", "done") && r.id !in i.older }, // T573b: the rest of it
            "Updating 40%" to { i.areaJob?.running == true },
            "Update queued" to { "a0001" in i.areaQueued && r!!.state == "done" }, // T406
            "Waiting" to { "a0001" in i.areaQueued },
            "Waiting" to { r!!.state == "pending" || r.state == "downloading" || (r.tripId != null && r.tripId in i.queued) },
            "Download stopped" to { r!!.state in setOf("failed", "cancelled", "refused") || r.error != null },
            "Part saved" to { r!!.state == "partial" },
            "Download stopped" to { r!!.state != "done" },
            "Update available" to { r!!.id in i.older },
            "Saved" to { r!!.pinned },
            "May be cleared" to { true },
        )
        return table.firstOrNull { it.second() }?.first
    }

    private val reached = HashSet<String>()

    /** One input checked: the join (one row per map), the word, the actions and Remove. */
    private fun check(c: Case) {
        val i = inputs(c)
        val rows = L.rows(i)
        fun no(msg: String): Nothing = fail("$msg\n  input: $c\n  rows: ${rows.joinToString("\n    ", "\n    ") { it.toString() }}")
        if (rows.map { it.id }.toSet().size != rows.size) no("a row id repeats")
        // The join: which rows must exist.
        val packNamed = i.packs.isNotEmpty() || i.records.any { it.pack == p && it.opaque == null } || i.jobs.any { jobShown(it) } ||
            i.regionJob?.state in setOf("building", "downloading", "paused", "failed") || i.removals.any { it.record.pack == p && it.record.opaque == null }
        val packRows = rows.filter { it.id == L.PACK + p }
        if (packRows.size != (if (packNamed) 1 else 0)) no("${packRows.size} rows for the pack, want ${if (packNamed) 1 else 0}")
        val areaRecord = i.records.firstOrNull { it.pack == null || it.opaque != null }
        val areaRemoval = i.removals.firstOrNull { it.record.pack == null || it.record.opaque != null }
        val areaRows = rows.filter { it.id.startsWith(L.AREA) }
        val wantAreas = listOfNotNull(areaRecord?.id, areaRemoval?.record?.id).size
        if (areaRows.size != wantAreas) no("${areaRows.size} area rows, want $wantAreas")
        if (rows.size != packRows.size + areaRows.size) no("a row that is neither the pack's nor an area's")
        // Every pack-backed record shows only through its pack's row, named by the newest.
        i.records.filter { it.pack == p && it.opaque == null }.maxByOrNull { it.createdAt }?.let { newest ->
            if (packRows.single().name != newest.name) no("the pack row is not named by the newest record")
        }
        // The words.
        for (row in packRows) {
            val want = packWord(i) ?: no("no line of the table holds for the pack row")
            if (row.state != want) no("pack row reads '${row.state}', the table says '$want'")
            if (L.PACK_WORDS.none { row.state.startsWith(it) }) no("'${row.state}' is not a pack row's word")
            reached += "pack:" + want.substringBefore(" 4").substringBefore(" 3").substringBefore(" at")
        }
        for (row in areaRows) {
            val rec = i.records.firstOrNull { it.id == row.recordId }
            val removal = i.removals.firstOrNull { it.record.id == row.recordId }
            val want = areaWord(rec, removal, i) ?: no("no line of the table holds for the area row")
            if (row.state != want) no("area row reads '${row.state}', the table says '$want'")
            if (L.AREA_WORDS.none { row.state.startsWith(it) }) no("'${row.state}' is not an area row's word")
            reached += "area:" + want.substringBefore(" 4").substringBefore(" 3").substringBefore(" at")
        }
        // Remove, by the join table's last column.
        for (row in rows) {
            val plan = L.removePlan(row, i)
            val busy = row.state.startsWith("Removing")
            if (busy) { if (row.actions.isNotEmpty() || plan != null) no("a row being removed offers ${row.actions}"); continue }
            if (plan == null) no("${row.id} offers no Remove")
            if (row.id.startsWith(L.AREA)) {
                // T406: a download again running or queued is only stopped; the area stays
                val rec = i.records.first { it.id == row.recordId }
                val stops = rec.opaque == null && (if (i.areaJob?.running == true) !i.areaJob.isNew else "a0001" in i.areaQueued)
                if (plan != (if (stops) L.RemovePlan(cancelArea = row.recordId) else L.RemovePlan(tripRemove = row.recordId))) no("an area row's Remove is $plan")
                continue
            }
            val job = i.jobs.firstOrNull { jobShown(it) }
            val pack = i.packs.firstOrNull()
            if (pack != null && job != null && (job.update || job.graphOnly)) {
                if (plan != L.RemovePlan(cancelJob = p)) no("an update's or a trail fetch's Remove is $plan, want the job stopped only")
            } else {
                val recs = i.records.filter { it.pack == p && it.opaque == null }.map { it.id }
                if (plan.records != recs) no("Remove takes records ${plan.records}, want every record naming the pack $recs")
                if ((plan.deletePack == p) != (pack != null || job != null)) no("Remove deletes the pack: ${plan.deletePack}")
            }
        }
    }

    @Test
    fun everySourceByEveryStateIsOneRowWithTheTablesWord() {
        var n = 0
        for (s in Source.entries) {
            if (s.pack) {
                val states = if (s.record) listOf("done", "failed") else listOf("done")
                for (pk in PackState.entries) for (j in JobKind.entries) for (g in RegionKind.entries) for (cat in listOf(null, CatalogStatus.UPDATE, CatalogStatus.INSTALLED))
                    for (rm in Removal.entries) for (removing in listOf(false, true)) for (st in states) for (err in listOf(false, true).takeIf { s.record } ?: listOf(false))
                        for (two in listOf(false, true).takeIf { s.record } ?: listOf(false)) {
                            check(Case(s, pk, j, g, cat, rm, removing, state = st, error = err, twoRecords = two)); n++
                        }
            } else {
                for (st in recordStates) for (err in listOf(false, true)) for (pin in listOf(false, true)) for (old in listOf(null, false, true))
                    for (q in listOf(false, true)) for (aj in AreaJobKind.entries) for (rm in Removal.entries) for (removing in listOf(false, true)) for (aq in listOf(false, true)) {
                        check(Case(s, state = st, error = err, pinned = pin, older = old, queued = q, areaJob = aj, removal = rm, removing = removing, areaQueued = aq)); n++
                    }
            }
        }
        // An unreadable record naming a pack: its own row, and the pack's apart from it.
        for (pk in PackState.entries) for (j in JobKind.entries) { check(Case(Source.OPAQUE, pk, j)); n++ }
        // Every word of both tables is reached by some input.
        val packWords = L.PACK_WORDS.map { "pack:$it" }.toSet()
        val areaWords = L.AREA_WORDS.map { "area:$it" }.toSet()
        assertEquals(emptySet(), packWords - reached, "pack words no input reached ($n inputs)")
        assertEquals(emptySet(), areaWords - reached, "area words no input reached ($n inputs)")
    }

    // --- the join table, line by line ---

    private fun rec(id: String, pack: String?, at: Long, name: String = id, area: AreaOfInterest = box) =
        Areas.Record(id = id, name = name, area = area, createdAt = at, state = "done", pack = pack, source = "sources")

    private val usable = L.Pack(p, 9_000_000, usable = true, hasDem = true, hasVector = true, bounds = listOf(-121.9, 46.7, -121.5, 46.95), minZoom = 8, maxZoom = 14, modifiedAt = 5)

    @Test
    fun aRecordNamingAPackOnThePhoneIsOneRowNamedByTheNewestRecord() {
        val i = L.Inputs(packs = listOf(usable), records = listOf(rec("a0001", p, 1, "Old name"), rec("a0002", p, 2, "New name")))
        val row = L.rows(i).single()
        assertEquals(L.PACK + p, row.id)
        assertEquals("New name", row.name)
        assertEquals("Saved", row.state)
        assertEquals("a0002", row.recordId)
        assertEquals(L.RemovePlan(records = listOf("a0001", "a0002"), deletePack = p), L.removePlan(row, i))
    }

    @Test
    fun aPackWithNoRecordIsNamedByItself() {
        val i = L.Inputs(packs = listOf(usable))
        val row = L.rows(i).single()
        assertEquals(p, row.name)
        assertEquals(listOf(L.SHOW_ON_MAP, L.START_HERE, L.EDIT_SHAPE, L.REMOVE), row.actions)
        assertEquals(L.RemovePlan(deletePack = p), L.removePlan(row, i))
        assertTrue(L.NEVER_CLEARED in row.detail && L.HOLDS_ALL in row.detail, row.detail.toString())
        assertTrue(row.detail.none { it.startsWith("From ") }, "a pack with no record says nothing of where it came from")
    }

    @Test
    fun aRecordWhosePackIsDownloadingReadsTheJob() {
        val job = L.Job(p, "running", "downloading", percent = 41.7, bytesDone = 4, bytesTotal = 10)
        val i = L.Inputs(records = listOf(rec("a0001", p, 1)), jobs = listOf(job))
        val row = L.rows(i).single()
        assertEquals("Downloading 41%", row.state)
        assertEquals(L.RemovePlan(records = listOf("a0001"), deletePack = p), L.removePlan(row, i))
    }

    @Test
    fun aPresentPackWithAJobIsOneRowByTheJob() {
        for ((job, word) in listOf(
            L.Job(p, "running", "downloading", percent = 40.0) to "Downloading 40%",
            L.Job(p, "running", "downloading", percent = 40.0, update = true) to "Updating 40%",
            L.Job(p, "running", "downloading", graphOnly = true) to "Fetching the trail network",
        )) {
            val i = L.Inputs(packs = listOf(usable), jobs = listOf(job))
            val row = L.rows(i).single()
            assertEquals(word, row.state, job.toString())
            val plan = L.removePlan(row, i)
            if (job.update || job.graphOnly) assertEquals(L.RemovePlan(cancelJob = p), plan, "the pack stays until a second Remove")
            else assertEquals(L.RemovePlan(deletePack = p), plan, "a fresh download's pack goes with it")
        }
    }

    @Test
    fun aRecordWhosePackIsGoneReadsNotOnThisPhoneWithRemoveOnly() {
        val i = L.Inputs(records = listOf(rec("a0001", p, 1)))
        val row = L.rows(i).single()
        assertEquals("Not on this phone", row.state)
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), row.actions)
        assertEquals(L.RemovePlan(records = listOf("a0001")), L.removePlan(row, i))
    }

    @Test
    fun aRecordWithNoPackIsAnAreaRowAndAnUnreadableOneKeepsItsOwn() {
        val drawn = Areas.Record(id = "a0003", name = "Drawn", area = polygon, createdAt = 1, state = "done", pinned = false)
        val opaque = rec("a0004", p, 2).copy(opaque = Areas.Record.Opaque(mapOf("id" to "a0004"), "a newer kind"))
        val i = L.Inputs(packs = listOf(usable), records = listOf(drawn, opaque))
        val rows = L.rows(i).associateBy { it.id }
        assertEquals(setOf(L.AREA + "a0003", L.AREA + "a0004", L.PACK + p), rows.keys)
        assertEquals("May be cleared", rows.getValue(L.AREA + "a0003").state)
        assertTrue(L.KEEP in rows.getValue(L.AREA + "a0003").actions)
        assertEquals("Needs a newer app", rows.getValue(L.AREA + "a0004").state)
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), rows.getValue(L.AREA + "a0004").actions)
        assertEquals(p, rows.getValue(L.PACK + p).name, "the unreadable record does not name the pack's row")
    }

    @Test
    fun anAreaKeptAsTilesSaysItRoutesOrThatItsRoutesPlanNearTheirEnds() {
        // T432 (ADR 0073, layer A): an area kept as tiles routes on its own network, or on end discs where that is too large.
        val drawn = Areas.Record(id = "a0003", name = "Drawn", area = polygon, createdAt = 1, state = "done")
        val routes = L.rows(L.Inputs(records = listOf(drawn))).single()
        assertTrue(L.HOLDS_TILES in routes.detail, "${routes.detail}")
        assertEquals("With routing and place search", L.HOLDS_TILES)
        val near = L.rows(L.Inputs(records = listOf(drawn), routesNearEnds = setOf("a0003"))).single()
        assertTrue(L.HOLDS_TILES_NEAR_ENDS in near.detail && L.HOLDS_TILES !in near.detail, "${near.detail}")
    }

    @Test
    fun aRegionJobBeforeItsDownloadIsThePacksRow() {
        val building = L.Inputs(regionJob = L.RegionJob(p, "building", percent = 10.0))
        assertEquals("Building", L.rows(building).single().state)
        assertEquals(L.RemovePlan(cancelRegion = true, dismissRegion = p), L.removePlan(L.rows(building).single(), building))
        val failed = L.Inputs(regionJob = L.RegionJob(p, "failed", actions = listOf("Retry", "Remove")))
        assertEquals("Download stopped", L.rows(failed).single().state)
        assertEquals(L.RemovePlan(dismissRegion = p), L.removePlan(L.rows(failed).single(), failed))
        assertTrue(L.rows(L.Inputs(regionJob = L.RegionJob(p, "done"))).isEmpty(), "a finished region job is its pack's row, not one of its own")
        val downloading = L.Inputs(regionJob = L.RegionJob(p, "downloading", bounds = listOf(-121.76, 46.77, -121.70, 46.80)), jobs = listOf(L.Job(p, "running", "downloading", percent = 10.0)))
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), L.rows(downloading).single().actions, "the region's box while its download runs")
    }

    @Test
    fun aRemovalKeepsItsPlaceAndTheRunningRowsComeFirst() {
        val old = rec("a0001", null, 1, area = disc)
        val gone = rec("a0002", null, 2, area = disc)
        val newest = rec("a0003", null, 3, area = disc)
        val job = L.Job("other", "running", "downloading", percent = 5.0, createdAt = 0)
        val rows = L.rows(L.Inputs(records = listOf(old, newest), removals = listOf(Areas.Removal(gone, 9)), jobs = listOf(job)))
        assertEquals(listOf(L.PACK + "other", L.AREA + "a0003", L.AREA + "a0002", L.AREA + "a0001"), rows.map { it.id })
        assertEquals("Removing", rows[2].state)
        assertNull(L.removePlan(rows[2], L.Inputs()))
    }

    @Test
    fun aCatalogUpdateIsTheRowsUpdate() {
        val i = L.Inputs(packs = listOf(usable), catalog = mapOf(p to CatalogStatus.UPDATE), active = p)
        val row = L.rows(i).single()
        assertEquals("Update available", row.state)
        assertEquals(listOf(L.SHOW_ON_MAP, L.UPDATE, L.EDIT_SHAPE, L.REMOVE), row.actions, "the primary pack has no Start here")
        assertTrue(L.STARTS_HERE in row.detail)
        // T361: the owner's name, and the line that is true since depth comes first (T354).
        assertEquals("Start here", L.START_HERE)
        assertEquals("The app opens on this map. Where another map is just as detailed, this one is shown.", L.STARTS_HERE)
    }

    /**
     * T406 (the owner, 2026-11-30): an area older than its source reads Update available; while its Update runs it reads
     * Updating with its percent, while it waits behind another area's download Update queued, and after it Saved; stopped, it
     * reads Update available again (the record kept whole, [AreaDownload]'s run end). Its Remove meanwhile only stops it.
     */
    @Test
    fun anAreasUpdateReadsUpdatingOrUpdateQueuedThenSaved() {
        val area = rec("a0001", null, 1, name = "Paradise", area = disc)
        val other = rec("a0002", null, 2, name = "Muir", area = corridor)
        val older = mapOf("a0001" to false)
        fun row(i: L.Inputs) = L.rows(i).first { it.recordId == "a0001" }
        val before = row(L.Inputs(records = listOf(area, other), older = older))
        assertEquals("Update available", before.state)
        assertTrue(L.UPDATE in before.actions)
        // queued behind Muir's download: the record is still whole and done
        val queuedIn = L.Inputs(records = listOf(area, other), older = older, areaJob = L.AreaJob("a0002", true, 10.0, isNew = true), areaQueued = setOf("a0001"))
        val queued = row(queuedIn)
        assertEquals("Update queued", queued.state)
        assertEquals(L.Tone.BUSY, queued.tone)
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), queued.actions, "no second Update while it waits")
        assertTrue(L.REMOVE_STOPS_ONLY in queued.detail)
        assertTrue(OLDER_NOTE !in queued.detail, "the older note's \"Update downloads ...\" is not offered while it waits")
        assertTrue(OLDER_NOTE in before.detail)
        assertEquals(L.RemovePlan(cancelArea = "a0001"), L.removePlan(queued, queuedIn))
        assertEquals("Downloading 10%", L.rows(queuedIn).first { it.recordId == "a0002" }.state)
        // running: the record reads downloading while its job runs
        val runningIn = L.Inputs(records = listOf(area.copy(state = "downloading"), other), older = older, areaJob = L.AreaJob("a0001", true, 42.4, isNew = false))
        val running = row(runningIn)
        assertEquals("Updating 42%", running.state)
        assertEquals(L.RemovePlan(cancelArea = "a0001"), L.removePlan(running, runningIn))
        // done: the source's versions recorded, so no longer older
        assertEquals("Saved", row(L.Inputs(records = listOf(area, other), areaJob = L.AreaJob("a0001", false, 100.0, isNew = false))).state)
        // stopped: the run's end keeps the record done at its old versions
        val stopped = row(L.Inputs(records = listOf(area, other), older = older, areaJob = L.AreaJob("a0001", false, 42.0, isNew = false)))
        assertEquals("Update available", stopped.state)
        assertEquals(L.RemovePlan(tripRemove = "a0001"), L.removePlan(stopped, L.Inputs()))
        // a Retry queued waits as a download does
        assertEquals("Waiting", row(queuedIn.copy(records = listOf(area.copy(state = "partial"), other))).state)
        // a pack's update that waits for another pack's download
        assertEquals("Update queued", L.jobWord(L.Job(p, "queued", "waiting", update = true)).first)
        assertEquals("Waiting", L.jobWord(L.Job(p, "queued", "waiting")).first)
        assertEquals("Update queued", L.UPDATE_QUEUED)
    }

    @Test
    fun percentsNeverReadAHundredBeforeTheEnd() {
        assertEquals("Downloading 99%", L.percentWord(L.DOWNLOADING, 99.96))
        assertEquals("Paused at 0%", L.percentWord(L.PAUSED, 0.4, at = true))
        assertEquals("Downloading", L.percentWord(L.DOWNLOADING, null))
    }

    @Test
    fun eachRowHasItsLevelAndOutline() { // T366
        val fine = L.Pack("rainier-fine", 9_000_000, true, true, true, listOf(-121.82, 46.80, -121.68, 46.90), 8, 14, vectorMaxZoom = 14, demMaxZoom = 14)
        val wide = L.Pack("rainier-wide", 9_000_000, true, true, true, listOf(-121.9, 46.7, -121.5, 46.95), 8, 13, vectorMaxZoom = 13, demMaxZoom = 11)
        val medium = rec("a0001", null, 1, area = box.at(io.github.jasondorjeshort.dystopo.areas.AreaDetail.MEDIUM))
        val rows = L.rows(L.Inputs(packs = listOf(fine, wide), records = listOf(medium), off = setOf("rainier-wide"))).associateBy { it.id }
        assertEquals(DetailOutline.Level.FULL, rows.getValue(L.PACK + "rainier-fine").level)
        assertEquals(DetailOutline.Level.OFF, rows.getValue(L.PACK + "rainier-wide").level, "a map that is off")
        assertEquals(DetailOutline.Level.MEDIUM, rows.getValue(L.AREA + "a0001").level)
        val j = rows.getValue(L.PACK + "rainier-fine").json(night = true)
        assertEquals("full", j["level"])
        val outline = j["outline"] as Map<*, *>
        assertEquals("#f0e6ff", outline["colour"])
        assertEquals(3.0, outline["width"])
        assertNull(outline["dash"])
        assertEquals(true, outline["night"])
        // On again, the wide map is low detail by its archives (map to z13, elevation to z11).
        assertEquals(DetailOutline.Level.LOW, L.rows(L.Inputs(packs = listOf(wide))).single().level)
    }

    // T386: a saved area's detail changed with its shape kept: the raise and the change on the row, the record's
    // new field read from files written before it, the resume check leaving a deferred raise alone, and the sentences.
    private fun drawnAt(d: D, id: String = "a0003", state: String = "done", raise: Areas.Record.Raise? = null, trip: String? = null) =
        Areas.Record(id = id, name = "Drawn", area = polygon.at(d), createdAt = 1, state = state, source = "sources", raise = raise, tripId = trip, bytes = 40L shl 20)

    @Test
    fun anAreasDetailIsChangedByEditShapeAndATripsFollowsTheTrip() {
        val drawn = L.rows(L.Inputs(records = listOf(drawnAt(D.FULL)))).single()
        assertTrue(L.EDIT_SHAPE in drawn.actions && "Detail" !in drawn.actions, drawn.actions.toString()) // T576: one way
        val trip = Areas.Record(id = "a0005", name = "Muir", area = corridor, createdAt = 1, state = "done", tripId = "r1", source = "sources")
        val row = L.rows(L.Inputs(records = listOf(trip))).single()
        assertTrue(TRIP_DETAIL_LINE in row.detail, row.detail.toString())
        assertEquals("Its detail follows the trip.", TRIP_DETAIL_LINE)
    }

    /** T573c: an area is a trip's only while trips alone ask for it, and it waits only while each of them does. */
    @Test
    fun aUsersAreaThatATripJoinedStaysHis() {
        val joined = Areas.Record(id = "a0005", name = "Muir", area = corridor, createdAt = 1, state = "done", tripId = "r1", source = "sources")
        fun row(ofTrips: Set<String>, vararg queued: String) =
            L.rows(L.Inputs(records = listOf(joined), queued = queued.toSet(), ofTrips = if (ofTrips.isEmpty()) emptyMap() else mapOf(joined.id to ofTrips))).single()
        val his = row(emptySet(), "r1")
        assertEquals(L.SAVED, his.state)
        assertTrue(TRIP_DETAIL_LINE !in his.detail, "${his.actions} ${his.detail}")
        assertTrue(his.detail.any { it.startsWith("Corridor") } && his.detail.none { it.startsWith("Trip corridor") }, his.detail.toString())
        val shared = row(setOf("r1", "r2"), "r1")
        assertEquals(L.SAVED, shared.state, "the other trip has it")
        assertTrue(TRIP_DETAIL_LINE in shared.detail && shared.detail.any { it.startsWith("Trip corridor") }, "${shared.actions} ${shared.detail}")
        assertEquals("Waiting", row(setOf("r1", "r2"), "r1", "r2").state)
    }

    @Test
    fun aRaiseThatWaitsKeepsTheRowSavedWithStartAndItsLine() {
        val waits = drawnAt(D.MEDIUM, raise = Areas.Record.Raise.of(polygon.at(D.LESS), deferred = true))
        val row = L.rows(L.Inputs(records = listOf(waits), raiseBytes = mapOf("a0003" to (12L shl 20)))).single()
        assertEquals(L.SAVED, row.state)
        assertTrue(L.START in row.actions && L.DOWNLOAD_AGAIN !in row.actions && L.RETRY !in row.actions, row.actions.toString())
        assertTrue("Medium detail waits: about 12 MB to download" in row.detail, row.detail.toString())
        assertEquals(DetailOutline.Level.LESS, row.level, "the level it holds whole")
        assertTrue("Zooms z8-13" in row.detail, "the zooms it holds whole: ${row.detail}")
        // Running: the word with its percent; cut short: Saved still, the line says it goes on.
        val running = L.rows(L.Inputs(records = listOf(waits.copy(state = "downloading", raise = waits.raise!!.copy(deferred = false))), areaJob = L.AreaJob("a0003", true, 40.0, isNew = false))).single()
        assertEquals("Adding detail 40%", running.state)
        assertTrue("Adding Medium detail" in running.detail)
        val partial = L.rows(L.Inputs(records = listOf(waits.copy(state = "partial", raise = waits.raise!!.copy(deferred = false))))).single()
        assertEquals(L.SAVED, partial.state)
        assertTrue("Adding Medium detail: part downloaded" in partial.detail && "Continues by itself" in partial.detail, partial.detail.toString())
    }

    @Test
    fun aChangeOfShapeOrDetailReadsChangingShapeWithItsProgress() {
        val r = drawnAt(D.LESS)
        val counting = L.rows(L.Inputs(records = listOf(r), lowerings = listOf(Areas.Lowering("a0003", "Less detail", 0)), indexing = true)).single()
        assertEquals("Changing shape", counting.state)
        assertTrue(L.INDEXING_LINE in counting.detail, counting.detail.toString())
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), counting.actions)
        val freeing = L.rows(L.Inputs(records = listOf(r), lowerings = listOf(Areas.Lowering("a0003", "Less detail", 0, done = 1200, total = 4000)))).single()
        assertTrue("Freeing: 1,200 of 4,000 tiles" in freeing.detail, freeing.detail.toString())
        assertTrue(L.DETAIL_WORDS.none { it in L.AREA_WORDS })
    }

    @Test
    fun aRecordSavedBeforeThePendingRaiseReadsNoneAndWritesNone() {
        // v0.1.13's files (before T386): every record reads with no raise, holds its own zooms, and writes no "raise" back.
        val main = javaClass.getResource("/areas/areas-v0.1.13.json")!!.readText()
        val sibling = javaClass.getResource("/areas/areas2-v0.1.13.json")!!.readText()
        val files = AreaFiles.decode(main, sibling)
        assertEquals(5, files.records.size)
        assertTrue(files.records.all { it.raise == null && it.heldArea == it.area })
        assertTrue("raise" !in files.mainText() && "raise" !in files.siblingText().orEmpty())
        // A record with a raise round-trips; its id is the new detail's, and it holds the old one.
        val waits = drawnAt(D.FULL, id = polygon.at(D.FULL).id, raise = Areas.Record.Raise.of(polygon.at(D.MEDIUM), deferred = true))
        val back = AreaFiles.decode(AreaFiles(listOf(waits)).mainText(), AreaFiles(listOf(waits)).siblingText()).records.single()
        assertEquals(waits.raise, back.raise)
        assertEquals(polygon.at(D.MEDIUM).id, back.heldArea.id)
        assertEquals(polygon.at(D.FULL).id, back.id)
        // A "raise" this build cannot read is none (the record reads as its own zooms).
        assertNull(Areas.Record.Raise.parse(mapOf("deferred" to true)))
    }

    @Test
    fun theResumeCheckNeverStartsARaiseLeftForLater() {
        val later = drawnAt(D.MEDIUM, state = "done", raise = Areas.Record.Raise.of(polygon.at(D.LESS), deferred = true))
        assertTrue(!unfinished(later), "a raise left for later is a finished record: nothing to resume")
        val stopped = later.copy(state = "partial")
        for (present in listOf(true, false)) {
            val d = decide(listOf(stopped), null, 0L, 2048, userPresent = present)
            assertEquals("deferred", d.unfinished.single()["why"])
            assertNull(d.start)
        }
        // Started and cut short: it goes on by itself, as any unfinished download.
        val started = later.copy(state = "partial", raise = later.raise!!.copy(deferred = false))
        assertEquals(started.id, decide(listOf(started), null, 0L, 2048, userPresent = true).start)
    }

    @Test
    fun aLowerAsksTheOtherPinsNotTheAreasOwnCover() {
        // The area's own cover still holds a tile below its new deepest zoom (an overzoomed view), so the clear must not ask it:
        // found on the emulator, where a Full to Less lower freed nothing while asking every pin.
        val less = polygon.at(D.LESS)
        val z14 = io.github.jasondorjeshort.dystopo.areas.TileCover.of(polygon.at(D.FULL), 14, 1)
        var x = -1
        var y = -1
        z14.forEachRow { yy, x0, _ -> if (x < 0) { x = x0; y = yy } }
        val key = "sources/dem/14/$x/$y.png"
        assertTrue(io.github.jasondorjeshort.dystopo.areas.AreaPins(listOf(io.github.jasondorjeshort.dystopo.areas.AreaPins.cover(less))).isPinned(key))
        val dropped = io.github.jasondorjeshort.dystopo.areas.TilesItem("dem", "png", "", mapOf(14 to z14), 0)
        assertTrue(removalMatcher(mapOf("sources/dem" to dropped)) { false }(key), "with no other pin it goes")
        val src = java.io.File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaEdit.kt").readText()
        assertTrue("pinnedByOthers(" in src, "the lower's clear asks the other pins")
    }

    @Test
    fun searchKeepsAnAreaWhileItsRaiseRunsWaitsOrWasCutShort() {
        val keep = io.github.jasondorjeshort.dystopo.app.search.AreaTiles::keptAsTiles
        val held = Areas.Record.Raise.of(polygon.at(D.MEDIUM), deferred = false)
        assertTrue(keep(drawnAt(D.MEDIUM)), "a finished area")
        assertTrue(keep(drawnAt(D.FULL, state = "downloading", raise = held)), "a raise downloading")
        assertTrue(keep(drawnAt(D.FULL, state = "done", raise = held.copy(deferred = true))), "a raise left for later")
        assertTrue(keep(drawnAt(D.FULL, state = "partial", raise = held)), "a raise cut short")
        assertTrue(!keep(drawnAt(D.FULL, state = "partial")), "a first download not finished stays out")
        assertTrue(!keep(drawnAt(D.FULL, state = "downloading")), "nor one still downloading")
    }

    @Test
    fun theSentencesOfDetail() {
        assertEquals("Less detail", detailLabel(polygon.at(D.LESS)))
        assertEquals("Medium detail", detailLabel(polygon.at(D.MEDIUM)))
        assertEquals("Full detail", detailLabel(polygon.at(D.FULL)))
        // Over the cap a raise offers a server or a smaller shape, never less detail; the stop line names the remedy that fits.
        val cap = raiseCapRefusalLine(4_601)!!
        assertEquals("Adding this detail needs about 4,700 map tiles, and the public map source allows 3,000 a download. Make the area smaller, or set a server in Settings › Sources.", cap)
        assertNull(raiseCapRefusalLine(3_000))
        assertTrue("less detail" !in capStoppedLine(false) && "server" in capStoppedLine(false))
        assertEquals(CAP_STOPPED, capStoppedLine(true))
        for (s in listOf(cap, capStoppedLine(false), TRIP_DETAIL_LINE)) assertTrue("OpenFreeMap" !in s && "OpenStreetMap" !in s, s)
    }
    // end T386

    // T421 (ADR 0075): "Your areas", then "Downloaded by the app"
    private val peaks = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.areaFor(46.8530, -121.7596, 30_000.0, 10)

    private fun peakRecord(name: String = "Seen from the Horizon view, 30 km around Liberty Cap") =
        Areas.Record(id = peaks.id, name = name, area = peaks.withName(name), createdAt = 9, pinned = true, state = "done", source = "sources", bytes = 6_000_000, estimateBytes = 6_000_000)

    @Test
    fun theAppsHoldingsAreListedBelowTheUsersAreasWithTheirTotal() {
        val drawn = rec("drawn", null, 3, "Paradise", disc).copy(pinned = true, bytes = 40_000_000)
        val trip = L.Trip(34L shl 20, "Muir", listOf(-121.8, 46.78, -121.7, 46.86), 3)
        val rows = L.rows(L.Inputs(packs = listOf(usable), records = listOf(drawn, peakRecord()), trip = trip, worldBytes = 28L shl 20))
        assertEquals(listOf("pack:$p", "area:drawn", "area:${peaks.id}", L.TRIP_ID, L.WORLD_ID), rows.map { it.id }, "the user's first, then the app's in their order")
        assertEquals(listOf(L.Section.YOURS, L.Section.YOURS, L.Section.APP, L.Section.APP, L.Section.APP), rows.map { it.section })
        val peak = rows[2]
        assertEquals("Seen from the Horizon view, 30 km around Liberty Cap", peak.name)
        assertEquals(listOf(L.SHOW_ON_MAP, L.REMOVE), peak.actions)
        assertTrue(peak.detail.none { "z0" in it || "elevation to" in it }, "no line reads elevation to z0: ${peak.detail}")
        assertTrue(L.IN_BUDGET in peak.detail)
        assertNull(peak.level, "a kept read is no map: no level swatch")
        assertEquals(L.RemovePlan(tripRemove = peaks.id), L.removePlan(peak, L.Inputs(records = listOf(peakRecord()))), "Remove as before")
        val t = rows[3]
        assertEquals(L.TRIP_HELD, t.name)
        assertEquals(34L shl 20, t.bytes)
        assertTrue(L.REMOVE !in t.actions && L.SHOW_ON_MAP in t.actions, "no Remove: navigation lets it go")
        val w = rows[4]
        assertEquals(L.WORLD_OVERVIEW, w.name)
        assertEquals(emptyList(), w.actions, "no Remove: the app restores it")
        assertEquals("Downloaded by the app · 68\u00A0MB", L.appHeading(rows))
        // The budget's rows: the kept area and the three app rows; the pack is outside the budget.
        assertEquals(40_000_000L + 6_000_000L + (34L shl 20) + (28L shl 20), L.budgetRowsBytes(rows))
        assertEquals("app", rows[4].json()["section"])
    }

    @Test
    fun theTripsRowIsThereOnlyWhileNavigatingAndAnOldReadIsRetitled() {
        val none = L.rows(L.Inputs(records = listOf(peakRecord("Peak names, 30 km around Liberty Cap")), worldBytes = 1L shl 20))
        assertTrue(none.none { it.id == L.TRIP_ID })
        assertEquals("Seen from the sky views, 30 km around Liberty Cap", none.first().name)
        val counting = L.tripRow(L.Trip(null, null, null))
        assertEquals(0L, counting.bytes)
        assertTrue(L.TRIP_COUNTING in counting.detail && counting.actions.isEmpty())
        assertEquals("Map and terrain for the next 3 km of your route, kept while you navigate.", counting.detail.first())
        assertEquals("Map and terrain for the next 1.9 mi of your route, kept while you navigate.", L.tripRow(L.Trip(1, null, null), io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET).detail.first())
        // No overview copy (never copied): no row; the heading still shows with what there is.
        val empty = L.rows(L.Inputs())
        assertEquals(emptyList(), empty)
        assertEquals("Downloaded by the app · 0\u00A0kB", L.appHeading(empty))
    }

    @Test
    fun aKeptReadBeingRemovedStaysInTheAppsSection() {
        val r = peakRecord()
        val rows = L.rows(L.Inputs(removals = listOf(Areas.Removal(r, 10, 1, 4))))
        assertEquals(L.Section.APP, rows.single().section)
        assertTrue(rows.single().state.startsWith(L.REMOVING))
    }

    @Test
    fun aKeptReadsRowIsSizedByWhatItsPinsHold() {
        // T421b: the verifier's case: a record of 378,472 bytes whose pinned tiles hold 1.47 MB; the row and the budget's sum say 1.47 MB
        val r = peakRecord().copy(bytes = 378_472)
        val held = 1_470_584L
        val rows = L.rows(L.Inputs(records = listOf(r), worldBytes = 1_750_461, peakBytes = mapOf(r.id to held)))
        assertEquals(held, rows.first().bytes)
        assertTrue("1.4 MB on this phone" in rows.first().detail, rows.first().detail.toString())
        assertEquals(held + 1_750_461, L.budgetRowsBytes(rows))
        // not yet counted (the index is built): the record's own figure
        assertEquals(378_472L, L.rows(L.Inputs(records = listOf(r))).first().bytes)
    }
    // end T421

    // T443c
    @Test
    fun anAreaHalfRefreshedSaysHowManyPlacesAreCurrent() {
        val r = rec("a0001", null, 1, "Paradise")
        fun inputs(at: Int, job: L.AreaJob? = null) = L.Inputs(records = listOf(r), older = mapOf(r.id to false), standings = mapOf(r.id to stands(newer = 100 - at)), areaJob = job)
        // An Update cut short: Update available (it is older), and the places current.
        val stopped = L.rows(inputs(30)).single()
        assertEquals(L.UPDATE_AVAILABLE, stopped.state)
        assertTrue("30 of 100 places current" in stopped.detail, stopped.detail.toString())
        assertTrue(stopped.detail.indexOf(OLDER_NOTE) < stopped.detail.indexOf("30 of 100 places current"), "after the older line")
        assertEquals(L.UPDATE, stopped.actions.firstOrNull { it == L.UPDATE })
        // While it runs: the Update's word and the same line, from no place current on.
        val running = L.rows(inputs(0, L.AreaJob(r.id, true, 0.0, isNew = false, wasDone = true))).single()
        assertEquals("Updating 0%", running.state)
        assertTrue("0 of 100 places current" in running.detail, running.detail.toString())
        // No line when every place is current, when none is and nothing runs, for a first download, or without a summary.
        for (i in listOf(inputs(100), inputs(0), inputs(0).copy(standings = emptyMap()))) {
            val row = L.rows(i).single()
            assertTrue(row.detail.none { it.endsWith("places current") }, row.detail.toString())
        }
        assertNull(L.refreshingLine(io.github.jasondorjeshort.dystopo.areas.CurrentCells(0, 40), L.AreaJob(r.id, true, 3.0, isNew = true)), "a first download")
        assertEquals("1 of 2 places current", L.placesCurrentLine(1, 2))
    }

    // end T443c

    // T443d
    @Test
    fun anAreaWhoseAutomaticRefreshGoesOnOverDaysSaysSoAndOffersUpdateNow() {
        val r = rec("a0001", null, 1, "Paradise")
        // Stopped at the day's limit: Update available, the places current, the days-left line, and Update now in place of Update.
        val waiting = L.rows(L.Inputs(records = listOf(r), older = mapOf(r.id to false), standings = mapOf(r.id to stands(newer = 70)), refreshDays = mapOf(r.id to 3))).single()
        assertEquals(L.UPDATE_AVAILABLE, waiting.state)
        assertTrue("Updating over about 3 days" in waiting.detail, waiting.detail.toString())
        assertTrue(waiting.detail.indexOf("30 of 100 places current") < waiting.detail.indexOf("Updating over about 3 days"), "after the places line")
        assertTrue(L.UPDATE_NOW in waiting.actions && L.UPDATE !in waiting.actions, waiting.actions.toString())
        // While its automatic run goes on (the record downloading): the Update's word and the line; no button while it runs.
        val running = L.rows(L.Inputs(records = listOf(r.copy(state = "downloading")), older = mapOf(r.id to false), refreshDays = mapOf(r.id to 2), areaJob = L.AreaJob(r.id, true, 40.0, isNew = false))).single()
        assertEquals("Updating 40%", running.state)
        assertTrue("Updating over about 2 days" in running.detail, running.detail.toString())
        // No line: all of it today (1 day), current again (not older), queued behind another download, or no plan for it.
        for (i in listOf(
            L.Inputs(records = listOf(r), older = mapOf(r.id to false), refreshDays = mapOf(r.id to 1)),
            L.Inputs(records = listOf(r), refreshDays = mapOf(r.id to 3)),
            L.Inputs(records = listOf(r), older = mapOf(r.id to false), refreshDays = mapOf(r.id to 3), areaQueued = setOf(r.id)),
            L.Inputs(records = listOf(r), older = mapOf(r.id to false)),
        )) {
            val row = L.rows(i).single()
            assertTrue(row.detail.none { it.startsWith("Updating over") } && L.UPDATE_NOW !in row.actions, "${row.detail} ${row.actions}")
        }
        assertEquals("Updating over about 1 day", RefreshCount.daysLine(1))
    }
    // end T443d

    // T573a: tables.md's states, by the area's blocks

    private val inBlocks = Areas.Record("a0001", "Rainier map", box, 3, state = "done", source = "sources", blocksOnly = true)

    /** 100 blocks of ten tiles, [newer] of them newer at the source and [lacking] not there. */
    private fun stands(newer: Int = 0, lacking: Int = 0, known: Boolean = true, speaks: Boolean = true) = AreaStanding(
        100, lacking, lacking, newer, 0, 1000, 1000L - 10 * lacking, 1000L - 10 * (lacking + newer), if (!known) null else if (newer > 0) setOf(io.github.jasondorjeshort.dystopo.areas.BlockLayer.MAP) else emptySet(), speaks,
    )

    private fun rowOf(r: Areas.Record, s: AreaStanding?, i: L.Inputs = L.Inputs()) = L.rows(i.copy(records = listOf(r), standings = listOfNotNull(s?.let { r.id to it }).toMap())).single()

    /** S-7: 3 of 100 blocks are newer, so its Update begins at 97%. */
    @Test
    fun anUpdateBeginsWhereItsBlocksAre() {
        val old = mapOf("a0001" to false)
        val before = rowOf(inBlocks, stands(newer = 3), L.Inputs(older = old))
        assertEquals(L.UPDATE_AVAILABLE, before.state)
        assertTrue(L.UPDATE in before.actions && OLDER_NOTE in before.detail && "97 of 100 places current" in before.detail, "$before")
        fun job(isNew: Boolean = false, wasDone: Boolean = true) = L.Inputs(older = old, areaJob = L.AreaJob("a0001", true, 0.0, isNew = isNew, wasDone = wasDone))
        val runs = inBlocks.copy(state = "downloading")
        val row = rowOf(runs, stands(newer = 3, speaks = false), job())
        assertEquals("Updating 97%", row.state)
        assertTrue("97 of 100 places current" in row.detail, row.detail.toString())
        assertEquals("Updating 95%", rowOf(runs, stands(newer = 3, lacking = 2, speaks = false), job()).state)
        // The download's own percent: a first download, one that goes on unfinished, and one of which nobody knows what is newer.
        assertEquals("Downloading 0%", rowOf(runs, stands(lacking = 3, speaks = false), job(isNew = true, wasDone = false)).state)
        assertEquals("Updating 97%", rowOf(runs, stands(lacking = 3, speaks = false), job(wasDone = false).copy(coverage = mapOf("a0001" to 0.97))).state) // T573b: from what it has
        assertEquals("Updating 0%", rowOf(runs, stands(lacking = 3, speaks = false), job(wasDone = false)).state, "and by no other count while nobody knows its share")
        assertEquals("Updating 0%", rowOf(runs, stands(newer = 3, known = false, speaks = false), job()).state)
        assertEquals("Updating 0%", rowOf(runs, null, job()).state)
    }

    /** S-3: what an upgrade, a damaged block or a removed map left out does not make it unfinished. */
    @Test
    fun aFinishedAreaWithoutItsEdgesReadsSaved() {
        val row = rowOf(inBlocks, stands(lacking = 3))
        assertEquals(L.SAVED, row.state)
        assertTrue(L.SOME_MISSING in row.detail && row.detail.any { it.endsWith("97% on this phone") }, row.detail.toString())
        assertTrue(L.UPDATE in row.actions && L.DOWNLOAD_AGAIN !in row.actions && L.RETRY !in row.actions, row.actions.toString())
        assertTrue(row.detail.none { it.endsWith("places current") || it == OLDER_NOTE }, row.detail.toString())
        // Never 100% of what lacks a tile.
        assertTrue(rowOf(inBlocks, AreaStanding(1000, 1, 1, 0, 0, 10_000, 9_999, 9_999, emptySet(), true)).detail.any { it.endsWith("99% on this phone") })
        // Where nobody can say what is newer, what is missing is known all the same; the record says the rest.
        assertTrue(L.SOME_MISSING in rowOf(inBlocks, stands(lacking = 3, known = false)).detail)
        assertEquals(L.UPDATE_AVAILABLE, rowOf(inBlocks, stands(lacking = 3, known = false), L.Inputs(older = mapOf("a0001" to false))).state)
        // Not while its Update waits or runs.
        assertTrue(L.SOME_MISSING !in rowOf(inBlocks, stands(lacking = 3), L.Inputs(areaQueued = setOf("a0001"))).detail)
        // Only the margin around it lacks some: the user lost nothing, and is told nothing.
        val edges = rowOf(inBlocks, AreaStanding(100, 0, 0, 0, 0, 1000, 1000, 1000, emptySet(), true, edges = 3))
        assertEquals(rowOf(inBlocks, stands()), edges)
        // S-1: all of it.
        val whole = rowOf(inBlocks, stands())
        assertEquals(L.SAVED, whole.state)
        assertTrue(L.SOME_MISSING !in whole.detail && L.DOWNLOAD_AGAIN in whole.actions && whole.detail.any { it.endsWith("100% on this phone") }, "$whole")
    }

    /** S-9: the record was never touched; the row says what the blocks say. */
    @Test
    fun anAutomaticRefreshCutShortReadsSaved() {
        val days = mapOf("a0001" to 3)
        val some = rowOf(inBlocks, stands(newer = 40), L.Inputs(older = mapOf("a0001" to false), refreshDays = days))
        assertEquals(L.UPDATE_AVAILABLE, some.state)
        assertTrue("60 of 100 places current" in some.detail && RefreshCount.daysLine(3) in some.detail && L.UPDATE_NOW in some.actions, "$some")
        // Its blocks all came, whatever the record's versions still say; or some lack.
        for (s in listOf(stands(), stands(lacking = 1))) {
            val row = rowOf(inBlocks, s, L.Inputs(older = mapOf("a0001" to false), refreshDays = days))
            assertEquals(L.SAVED, row.state)
            assertTrue(row.detail.none { it == OLDER_NOTE || it == RefreshCount.daysLine(3) || it.endsWith("places current") }, row.detail.toString())
        }
    }

    /** S-4 and S-20: without its blocks' word, or unpinned, a row is what it was. */
    @Test
    fun anAreaNotYetMovedReadsItsRecord() {
        for (old in listOf(emptyMap(), mapOf("a0001" to false), mapOf("a0001" to true))) for (r in listOf(inBlocks.copy(blocksOnly = false), inBlocks.copy(pinned = false), inBlocks.copy(state = "partial"))) {
            val i = L.Inputs(older = old, coverage = mapOf("a0001" to 0.5))
            assertEquals(rowOf(r, null, i), rowOf(r, stands(newer = 3, lacking = 3, speaks = false), i), "$old $r")
        }
    }

    /** S-5: a tap on an area whose tiles are being moved waits, and says for what. */
    @Test
    fun aTapWaitsForTheTidying() {
        val i = L.Inputs(areaQueued = setOf("a0001"), tidying = setOf("a0001"), indexing = true)
        val row = rowOf(inBlocks, stands(speaks = false), i)
        assertEquals(L.UPDATE_QUEUED, row.state)
        assertTrue("Starts by itself once the maps on this phone are tidied." in row.detail && L.QUEUED_FOR_COUNT !in row.detail, row.detail.toString())
        assertEquals(listOf(L.SHOW_ON_MAP, L.EDIT_SHAPE, L.REMOVE), row.actions)
        assertEquals(L.WAITING, rowOf(inBlocks.copy(state = "pending"), null, i).state)
        assertTrue(L.QUEUED_FOR_TIDYING !in rowOf(inBlocks, null, i.copy(areaQueued = emptySet())).detail)
        assertTrue("the disk is gone" in rowOf(inBlocks, stands(), L.Inputs(areaQueued = setOf("a0001"), trouble = "the disk is gone")).detail)
    }

    /** S-8: an Update cut short goes on by itself, and the row says why it stopped and when it goes on. */
    @Test
    fun anUpdateCutShortSaysWhyAndGoesOn() {
        val r = inBlocks.copy(error = RESUME_STALLED)
        val both = setOf("a0001")
        assertEquals(both to both, L.waits(listOf("a0001"), listOf(r), emptySet()))
        assertEquals(both to emptySet<String>(), L.waits(listOf("a0001"), listOf(inBlocks), emptySet()))
        assertEquals(both to emptySet<String>(), L.waits(listOf("a0001"), listOf(r), both), "it waits for the tidying")
        assertEquals(emptySet<String>() to emptySet<String>(), L.waits(listOf("a0001"), listOf(r.copy(state = "partial")), emptySet()), "S-16: its record says it")
        assertEquals(emptySet<String>() to emptySet<String>(), L.waits(emptyList(), listOf(r), emptySet()))
        val i = L.Inputs(areaQueued = both, areaCut = both, opensAt = 90_000L, now = 0L)
        val row = rowOf(r, stands(newer = 3), i)
        assertEquals(L.UPDATE_QUEUED, row.state)
        assertTrue(RESUME_STALLED in row.detail && "Continues by itself in about 2 min" in row.detail, row.detail.toString())
        assertEquals(listOf(L.SHOW_ON_MAP, L.UPDATE_NOW, L.EDIT_SHAPE, L.REMOVE), row.actions)
        // After a stop by the system it goes on with the system's job, else with the user: then no line says that it would.
        fun line(byItself: Boolean) = rowOf(r.copy(error = RESUME_PAUSED), stands(newer = 3), i.copy(stopped = true, byItself = byItself)).detail
        assertTrue(line(true).any { it.startsWith("Continues") } && RESUME_PAUSED in line(true))
        assertTrue(line(false).none { it.startsWith("Continues") } && RESUME_PAUSED in line(false))
        // S-16: the same for an unfinished one.
        val open = inBlocks.copy(state = "partial", error = RESUME_STALLED)
        assertTrue("Continues in about 2 min while Dystopo is open" in rowOf(open, null, L.Inputs(opensAt = 90_000L, now = 0L, byItself = false)).detail)
        assertTrue(rowOf(open, null, L.Inputs(stopped = true, byItself = false)).detail.none { it.startsWith("Continues") })
    }

    /** S-11 and S-12: a finished area whose Update stopped for good has lost nothing: it reads Update available, with the reason. */
    @Test
    fun aStoppedUpdateReadsUpdateAvailable() {
        for (line in listOf(capTilesLine(L.UPDATE), capContinueLine(L.UPDATE), UPDATE_STOPPED, "3 tiles could not be fetched.")) {
            val r = inBlocks.copy(error = line, autoResume = AutoResume(stopped = AutoResume.STOP_CAP))
            for (s in listOf(stands(newer = 3), stands(lacking = 3), stands(3, 3))) for (behind in listOf(emptySet(), setOf("a0001"))) {
                val row = rowOf(r, s, L.Inputs(older = mapOf("a0001" to false), elevationBehind = behind))
                assertEquals(L.UPDATE_AVAILABLE, row.state, "$line ${s.json()}")
                assertTrue(line in row.detail && L.UPDATE in row.actions && L.RETRY !in row.actions && L.SOME_MISSING !in row.detail, "$row")
            }
            // Meanwhile all of it came another way, by another area's download.
            val row = rowOf(r, stands())
            assertEquals(L.SAVED, row.state)
            assertTrue(line !in row.detail && L.DOWNLOAD_AGAIN in row.actions, "$row")
        }
    }

    /** An area that the budget refused when its turn came: the reason, and a tap that tries again. */
    @Test
    fun aRefusedNewAreaStaysWithItsReason() {
        val why = areaBudgetError(900L * 1_048_576, 200L * 1_048_576, 0L, 1024)!!
        val r = inBlocks.copy(state = "partial", blocksOnly = false, error = why, autoResume = AutoResume(stopped = AutoResume.STOP_REFUSED, budgetMb = 1024))
        val row = rowOf(r, null)
        assertEquals(L.STOPPED, row.state)
        assertTrue(why in row.detail && L.RETRY in row.actions && L.REMOVE in row.actions, "$row")
        assertTrue(row.detail.none { it.startsWith("Continues") }, "$row")
    }

    /** An Update that the user cancelled is offered as before; nothing but a tap begins it. */
    @Test
    fun aCancelledUpdateIsStillOffered() {
        for (s in listOf(stands(newer = 3), null)) {
            val row = rowOf(inBlocks.copy(cancelled = true), s, L.Inputs(older = mapOf("a0001" to false)))
            assertEquals(L.UPDATE_AVAILABLE, row.state)
            assertTrue(L.UPDATE in row.actions && OLDER_NOTE in row.detail && row.detail.none { it.startsWith("Continues") }, "$row")
        }
    }

    /** S-14 and S-15: on the public map source an unfinished area goes on with a tap, and does not say that it would by itself. */
    @Test
    fun anUnfinishedAreaWithoutATapWaitsForOne() {
        for (line in listOf(WAITS_FOR_TAP, capTilesLine(L.CONTINUE), capContinueLine(L.CONTINUE))) {
            val waits = inBlocks.copy(state = "partial", error = line, autoResume = AutoResume(stopped = AutoResume.STOP_CAP))
            val row = rowOf(waits, stands(lacking = 30, speaks = false), L.Inputs(coverage = mapOf("a0001" to 0.6)))
            assertEquals("60% saved", row.state) // T573b
            assertEquals(L.PART_SAVED, rowOf(waits, stands(lacking = 30, speaks = false)).state, "by no other count while its share is not known")
            assertTrue(line in row.detail && L.CONTINUE in row.actions && L.RETRY !in row.actions, "$row")
            assertTrue(row.detail.none { it.startsWith("Continues") }, "$row")
        }
    }

    /** Every record beside every standing gives one row of the table's words, and S 1 only where the row offers Update. */
    @Test
    fun everyRecordAndStandingHasOneRow() {
        for (st in recordStates) for (err in listOf(null, "the connection dropped")) for (pin in listOf(false, true)) for (old in listOf(null, false, true)) for (queued in listOf(false, true))
            for (job in listOf(null, L.AreaJob("a0001", true, 40.0, isNew = false, wasDone = st == "done"))) for (s in listOf(null, stands(), stands(newer = 3), stands(lacking = 3), stands(3, 3), stands(0, 3, known = false))) {
                val r = inBlocks.copy(state = st, error = err, pinned = pin)
                val t = s?.let { AreaStanding(it.blocks, it.missing, it.lacking, it.newer, 0, it.tiles, it.tilesHeld, it.tilesDone, it.newerIn, r.goesByBlocks) }
                val row = rowOf(r, t, L.Inputs(older = old?.let { mapOf("a0001" to it) }.orEmpty(), areaQueued = if (queued) setOf("a0001") else emptySet(), areaJob = job))
                val what = "$r $old $queued $job ${t?.json()}: $row"
                assertTrue(L.AREA_WORDS.any { row.state.startsWith(it) } || Regex("\\d+% saved").matches(row.state), what)
                if (L.SOME_MISSING in row.detail) assertTrue(row.state == L.SAVED && L.UPDATE in row.actions && t!!.speaks, what)
                if (t?.speaks == true && job == null && !queued && err == null) assertEquals(if (if (t.newerIn == null) old != null else t.newer > 0) L.UPDATE_AVAILABLE else L.SAVED, row.state, what)
            }
    }
    // end T573a

    // T576: what the closed row says, by the exact words

    private fun lineOf(r: Areas.Record, s: AreaStanding? = null, here: Double? = 0.6, i: L.Inputs = L.Inputs()): String? =
        rowOf(r, s, i.copy(coverage = here?.let { mapOf(r.id to it) }.orEmpty())).stateLine

    private fun running(percent: Double, wasDone: Boolean = false) = L.Inputs(areaJob = L.AreaJob("a0001", true, percent, isNew = !wasDone, wasDone = wasDone))

    /** The user is told of a state only where there is something to know. */
    @Test
    fun aWholeAreaSaysNothing() {
        assertNull(lineOf(inBlocks, stands()))
        assertNull(lineOf(inBlocks))
        assertNull(lineOf(inBlocks.copy(blocksOnly = false)))
        assertEquals("May be cleared", lineOf(inBlocks.copy(pinned = false), stands()))
        assertEquals("Some of it is not on this phone", lineOf(inBlocks, stands(lacking = 3)))
        assertEquals("Update available", lineOf(inBlocks, stands(newer = 3)))
        assertEquals("Update available", lineOf(inBlocks, null, i = L.Inputs(older = mapOf("a0001" to false))))
        assertEquals("Building", lineOf(inBlocks, stands(), i = L.Inputs(routeBuilds = mapOf("a0001" to L.RouteBuild("running", 1, 4)))))
        // The word that the routes and the tests read stays beside it.
        val j = rowOf(inBlocks, stands()).json()
        assertEquals("Saved", j["state"])
        assertTrue("stateLine" in j && j["stateLine"] == null, j.toString())
    }

    @Test
    fun aDownloadSaysHowFarItIs() {
        val part = inBlocks.copy(state = "downloading")
        assertEquals("Downloading: 60%", lineOf(part, i = running(5.0)))
        assertEquals("Downloading: 5%", lineOf(part, here = null, i = running(5.0)))
        assertEquals("Updating: 97%", lineOf(part, stands(newer = 3, speaks = false), i = running(5.0, wasDone = true)))
        assertEquals("Updating: 98%", lineOf(part, stands(newer = 3, speaks = false), i = running(98.4, wasDone = true)), "T618: its blocks were counted a while ago")
        assertEquals("Waiting", lineOf(inBlocks.copy(state = "pending")))
        assertEquals("Waiting", lineOf(inBlocks.copy(state = "partial"), i = L.Inputs(areaQueued = setOf("a0001"))))
        assertEquals("Update queued", lineOf(inBlocks, i = L.Inputs(areaQueued = setOf("a0001"))))
    }

    /** T618, T619: the resumed download of an unfinished area writes "done" a moment before it ends: it is no update for that moment. */
    @Test
    fun aResumedDownloadThatIsEndingSaysDownloading() {
        val ending = L.Inputs(areaJob = L.AreaJob("a0001", true, 100.0, isNew = false, wasDone = false))
        for (s in listOf(null, stands())) {
            assertTrue(rowOf(inBlocks, s, ending).state.startsWith("Downloading"), "$s")
            assertTrue(lineOf(inBlocks, s, here = 1.0, i = ending)!!.startsWith("Downloading"), "$s")
        }
        assertTrue(rowOf(inBlocks, stands(), L.Inputs(areaJob = L.AreaJob("a0001", true, 100.0, isNew = false, wasDone = true))).state.startsWith("Updating"))
    }

    /** T619: a finished area is as large as it is, and no estimate stands beside that; an unfinished one says the size of all of it by what it lacks. */
    @Test
    fun theSizeLine() {
        val mb = 1L shl 20
        fun line(r: Areas.Record, s: AreaStanding? = null, i: L.Inputs = L.Inputs()) = rowOf(r.copy(bytes = 63 * mb, estimateBytes = 99 * mb), s, i).detail.single { "downloaded" in it && "MB" in it }
        assertEquals("63 MB downloaded \u00b7 100% on this phone", line(inBlocks, stands()))
        assertEquals("63 MB downloaded", line(inBlocks))
        assertEquals("63 MB downloaded", line(inBlocks, null, L.Inputs(areaJob = L.AreaJob("a0001", true, 10.0, isNew = false, wasDone = true))))
        val part = inBlocks.copy(state = "partial")
        val left = AreaStanding(100, 3, 3, 0, 0, 1000, 970, 970, emptySet(), true, bytesLeft = 7 * mb)
        assertEquals("63 MB downloaded (about 70 MB planned) \u00b7 97% on this phone", line(part, left))
        assertEquals("63 MB downloaded (about 99 MB planned)", line(part))
        assertTrue("(about 99 MB planned)" in line(part.copy(state = "downloading"), left, running(5.0)), "its download writes the size")
        assertTrue("planned" !in line(part, null, L.Inputs(counting = setOf("a0001"))), "T618: nothing is said before it is counted")
    }

    /** Added detail: the map is there all the while (the owner's example, "Map ready, adding detail: 60%"). */
    @Test
    fun addedDetailSaysThatTheMapIsReady() {
        val raise = Areas.Record.Raise.of(polygon.at(D.LESS), deferred = false)
        fun r(state: String, deferred: Boolean = false) = drawnAt(D.FULL, id = "a0001", state = state, raise = raise.copy(deferred = deferred))
        assertEquals("Map ready, adding detail: 60%", lineOf(r("downloading"), i = running(60.0)))
        assertEquals("Waiting", lineOf(r("pending")))
        assertEquals("Map ready, detail not added", lineOf(r("done", deferred = true)))
        assertEquals("Map ready, detail not added", lineOf(r("partial").copy(error = RESUME_STALLED)))
    }

    /** Why it stopped, from the sentence kept in the record: what an older app wrote reads as well. */
    @Test
    fun aStoppedDownloadSaysWhyInFewWords() {
        val part = inBlocks.copy(state = "partial")
        fun stop(error: String?, here: Double? = 0.6) = lineOf(part.copy(error = error), here = here)
        assertEquals("Stopped: the phone is full", stop(PHONE_FULL))
        assertEquals("Paused: the network stopped answering", stop(RESUME_STALLED))
        for (closed in listOf(RESUME_INTERRUPTED, RESUME_PAUSED, null)) {
            assertEquals("Paused at 60%", stop(closed), "$closed")
            assertEquals("Not finished", stop(closed, here = null), "$closed")
        }
        assertEquals("Stopped: it kept failing", stop(RESUME_STOPPED))
        assertEquals("Stopped: over the storage budget", stop(areaBudgetError(900L shl 20, 200L shl 20, 0L, 1024)!!))
        assertEquals("Stopped: over the storage budget", stop(budgetError(900L shl 20, 200L shl 20, 0L, 1024)!!))
        assertEquals("Stopped: no map source", stop(AreaDownload.NO_SOURCE))
        assertEquals("Stopped: no map source", stop(EDIT_NO_SOURCE))
        for (saved in listOf(EDIT_SAVED, EDIT_DETAIL_SAVED, null)) for (raise in listOf(true, false)) assertEquals("Stopped: no map source", stop(startRefused(AreaDownload.NO_SOURCE, saved, raise)), "$saved $raise")
        assertEquals("Download stopped", stop("the connection dropped"))
        assertEquals("Paused at 60%", lineOf(inBlocks.copy(state = "cancelled")))
        assertEquals("Paused at 60%", lineOf(part.copy(cancelled = true)))
        for (spent in listOf(capTilesLine(L.CONTINUE), capContinueLine(L.CONTINUE), WAITS_FOR_TAP)) {
            val r = part.copy(error = spent, autoResume = AutoResume(stopped = AutoResume.STOP_CAP))
            assertEquals("60% saved, Continue for more", lineOf(r), spent)
            assertEquals("Not finished, Continue for more", lineOf(r, here = null), spent)
        }
    }

    private fun back(places: Int, newer: Int = 0) = AreaStanding(100, 3, 3, newer, places, 1000, 970, 970, emptySet(), true)

    /** The places that failed go before a percentage, and Retry asks for them again. */
    @Test
    fun placesThatFailedAreCounted() {
        val part = inBlocks.copy(state = "partial")
        for (e in listOf(null, RESUME_STOPPED, "12 tiles could not be fetched.")) assertEquals("3 places could not be fetched", lineOf(part.copy(error = e), back(3)), "$e")
        assertEquals("1 place could not be fetched", lineOf(part, back(1)))
        assertEquals("Stopped: the phone is full", lineOf(part.copy(error = PHONE_FULL), back(3)), "what else stopped it goes first")
        val whole = rowOf(inBlocks, back(3))
        assertEquals("3 places could not be fetched", whole.stateLine)
        assertTrue(L.RETRY in whole.actions, whole.actions.toString())
    }

    /** Nothing of the area is lost by an Update that stopped. */
    @Test
    fun aStoppedUpdateSaysThatItWasTheUpdate() {
        fun stop(error: String) = lineOf(inBlocks.copy(error = error), stands(newer = 3))
        assertEquals("Update stopped: it kept failing", stop(UPDATE_STOPPED))
        assertEquals("Update stopped: the phone is full", stop(PHONE_FULL))
        assertEquals("Update paused: the network stopped answering", stop(RESUME_STALLED))
        assertEquals("Update stopped: over the storage budget", stop(areaBudgetError(900L shl 20, 200L shl 20, 0L, 1024)!!))
        for (e in listOf(RESUME_INTERRUPTED, "the connection dropped", capTilesLine(L.UPDATE))) assertEquals("Update available", stop(e), e)
        assertNull(lineOf(inBlocks.copy(error = UPDATE_STOPPED), stands()), "all of it came another way")
    }

    /** T576: squares only for a row that says places failed, and only those not here that the loop has put back; no other area is asked. */
    @Test
    fun onlyWhatWasPutBackIsDrawn() {
        fun key(x: Int) = BlockKey(BlockLayer.MAP, BlockLayer.MAP.root, x, 9)
        val asked = ArrayList<String>()
        val blocks = { id: String -> asked += id; listOf(BlockNeed(key(3), 14, BlockState.MISSING), BlockNeed(key(6), 14, BlockState.MET), BlockNeed(key(9), 14, BlockState.MISSING)) }
        val got = heldOf(L.Inputs(standings = mapOf("a" to back(1), "b" to back(0))), blocks) { it != key(9) }
        assertEquals(setOf("a"), got.keys)
        assertEquals(heldSquares(listOf(key(3))), got["a"])
        assertEquals(listOf("a"), asked)
    }

    /** T576: neighbours in a row are one box; a square that the map and the elevation both miss is drawn once. */
    @Test
    fun theSquaresThatFailedAreAFewBoxes() {
        fun key(l: BlockLayer, x: Int, y: Int) = BlockKey(l, l.root, x, y)
        assertEquals(emptyList(), heldSquares(emptyList()))
        val m = BlockLayer.MAP
        val n = 1 shl m.root
        val boxes = heldSquares(listOf(key(m, 5, 9), key(m, 3, 9), key(m, 4, 9), key(m, 7, 9), key(m, 3, 10), key(m, 3, 10)))
        assertEquals(listOf(3 to 6, 7 to 8, 3 to 4), boxes.map { b -> listOf(b.minLon, b.maxLon).map { Math.round((it + 180) / 360 * n).toInt() }.let { it[0] to it[1] } })
        assertTrue(boxes.all { it.minLat < it.maxLat })
        assertEquals(boxes[0].minLat, boxes[2].maxLat, 1e-9)
        val e = BlockLayer.ELEVATION
        if (e.root == m.root) assertEquals(1, heldSquares(listOf(key(m, 3, 9), key(e, 3, 9))).size)
    }

    @Test
    fun whatIsBeingChangedOrCannotBeReadSaysSo() {
        assertEquals("Changing shape", lineOf(inBlocks, i = L.Inputs(lowerings = listOf(Areas.Lowering("a0001", "Rainier map", 1L)))))
        val newer = inBlocks.copy(opaque = Areas.Record.Opaque(mapOf("id" to "a0001"), "a newer kind"))
        assertEquals("Needs a newer app", lineOf(newer))
        val lost = inBlocks.copy(opaque = Areas.Record.Opaque(mapOf("id" to "a0001", io.github.jasondorjeshort.dystopo.areas.WantStubs.STUB to true), "lost"))
        assertTrue(Areas.detailsLost(lost))
        assertEquals("Details could not be read", lineOf(lost))
        fun going(done: Int, total: Int?) = L.rows(L.Inputs(removals = listOf(Areas.Removal(inBlocks, 9, done, total)))).single().stateLine
        assertEquals("Removing: 30%", going(30, 100))
        assertEquals("Removing", going(0, null))
        assertEquals("Removing", rowOf(inBlocks, stands(), L.Inputs(removing = setOf("area:a0001"))).stateLine)
    }

    /** What the app keeps by itself, and a trip's corridor: "Held for this trip" is in the opened row. */
    @Test
    fun theAppsRowsAndATripsSayNothingWhileCurrent() {
        val trip = Areas.Record(id = "a0001", name = "Muir", area = corridor, createdAt = 1, state = "done", tripId = "r1", source = "sources")
        val row = L.rows(L.Inputs(records = listOf(trip))).single()
        assertNull(row.stateLine)
        assertTrue(L.TRIP_HELD in row.detail, row.detail.toString())
        assertEquals("Downloading: 60%", lineOf(trip.copy(state = "downloading"), i = running(5.0)))
        assertNull(L.rows(L.Inputs(records = listOf(peakRecord()))).single().stateLine)
        assertNull(L.worldRow(1L shl 20).stateLine)
        assertEquals("In use", L.tripRow(L.Trip(1L, null, null)).stateLine)
        val roads = inBlocks.copy(area = io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsArea(io.github.jasondorjeshort.dystopo.boundaries.Countries.byCode("USA")!!)!!)
        val of = L.Inputs(roads = mapOf("a0001" to "United States"))
        assertNull(lineOf(roads, i = of))
        assertEquals("Not finished", lineOf(roads.copy(state = "partial"), i = of))
        assertEquals("Downloading: 60%", lineOf(roads.copy(state = "downloading"), i = running(5.0).copy(roads = of.roads)))
        assertEquals("Not on this phone", L.roadsOfferRow(io.github.jasondorjeshort.dystopo.routing.RoadsLayer.Offer("CAN", "Canada", 10, 28L shl 20)).stateLine)
    }

    /** Every row of the tables: a map file's says its word as before, and no area's says "Saved" or another word of the old list. */
    @Test
    fun noAreaSaysAWordThatIsNotTrue() {
        val old = listOf("Saved", "Part saved", "Lowering detail", "Adding detail")
        for (st in recordStates) for (err in listOf(null, "the connection dropped", RESUME_STOPPED, PHONE_FULL)) for (pin in listOf(false, true)) for (queued in listOf(false, true)) for (here in listOf(null, 0.6))
            for (s in listOf(null, stands(), stands(newer = 3), stands(lacking = 3), stands(0, 3, known = false), back(3))) {
                val r = inBlocks.copy(state = st, error = err, pinned = pin)
                val row = rowOf(r, s, L.Inputs(areaQueued = if (queued) setOf("a0001") else emptySet(), coverage = here?.let { mapOf("a0001" to it) }.orEmpty()))
                assertTrue(old.none { row.stateLine?.startsWith(it) == true }, "$r $s: $row")
                assertTrue(row.stateLine != null || st == "done" && pin, "it is silent only when whole: $row")
            }
        for (pack in PackState.entries.filter { it != PackState.ABSENT }) for (job in JobKind.entries) {
            val row = L.rows(inputs(Case(Source.IMPORT, pack = pack, job = job))).single()
            assertEquals(row.state, row.stateLine, "a map file's row is as it was")
        }
    }
    // end T576
}
