package io.github.jasondorjeshort.dystopo.areas

/**
 * T443g (ADR 0060, build step 3): what the ledger knows of a cell, as [CellProgress] reads it. [records] are the live
 * records of a key (every version held, none removed: [CellLedgerFormat]'s resolution already applied), in no order.
 *
 * The phone (T443b) answers it from its ledger (`no_backup/tiles.cells`) for the cells of the area being walked; a test
 * from a list ([of]). Read only while a [CellProgress] is used; the writer appends the records [CellProgress.completed],
 * [CellProgress.failed] and [CellProgress.retried] make, and a new view reads them.
 */
fun interface CellLedgerView {
    /** The live records of [key], one per version held. */
    fun records(key: CellKey): List<CellRecord>

    /** The live record of [key] at [version]; null when none. */
    fun record(key: CellKey, version: String): CellRecord? = records(key).lastOrNull { it.version == version }

    companion object {
        /** No ledger (none yet, or one being built): every cell reads absent. */
        val EMPTY = CellLedgerView { emptyList() }

        /**
         * The view of [records] read in journal order, resolved as [CellLedgerFormat] says: a later record of the same key
         * and version replaces the earlier one whole, a record with `removed` deletes that key and version.
         */
        fun of(records: Iterable<CellRecord>): CellLedgerView {
            val byKey = HashMap<CellKey, LinkedHashMap<String, CellRecord>>()
            for (r in records) {
                if (r.removed) byKey[r.key]?.remove(r.version) else byKey.getOrPut(r.key) { LinkedHashMap() }[r.version] = r
            }
            return CellLedgerView { key -> byKey[key]?.values?.toList().orEmpty() }
        }
    }
}

/**
 * T443g: the tiles of a cell present in the store at the version the cell must carry ([CellFreshness.version]), as a mask
 * ([Cells.bit]). The phone answers it from `TileIndex` (the record of what is present, ADR 0060's One catalogue: its keys
 * name the route's version, `<source>/<route>@<version>/z/x/y`); a test from a [CellSet] ([of]).
 */
fun interface HeldTiles {
    fun mask(key: CellKey): Long

    companion object {
        val NONE = HeldTiles { 0L }

        /** The tiles of [set]. */
        fun of(set: CellSet) = HeldTiles { set.mask(it) }
    }
}

/**
 * T443g: the version a present cell must carry, per route ([versions], as a manifest's `versions` names them: `dem`,
 * `osm`; a route not named is unversioned, ""), and S1's age rule (ADR 0060, Staleness) for an unversioned route when
 * [byAge] is set: a cell whose tiles were made whole longer ago than [VECTOR_MAX_AGE_MS] (vector) or [DEM_MAX_AGE_MS]
 * (DEM) before [nowMs] is stale. [byAge] is off by default: a resume fetches what is missing, and whether an old cell is
 * fetched again is a refresh's choice (T443c, the refresh settings), not the walk's.
 */
data class CellFreshness(val versions: Map<String, String> = emptyMap(), val nowMs: Long = 0L, val byAge: Boolean = false) {
    /** The version a present cell of [key] must carry ("" for an unversioned route). */
    fun version(key: CellKey): String = versions[key.route] ?: ""

    /** The age past which a cell of [key] made whole at [version] is stale; null when no age rule applies. */
    fun maxAgeMs(key: CellKey): Long? = when {
        !byAge || version(key).isNotEmpty() -> null
        key.route == AreaManifest.ROUTE_DEM -> DEM_MAX_AGE_MS
        else -> VECTOR_MAX_AGE_MS
    }

    companion object {
        /** S1: an unversioned vector cell is stale 30 days after it was made whole. */
        const val VECTOR_MAX_AGE_MS = 30L * 24 * 3600 * 1000

        /** S1: an unversioned DEM cell is stale 365 days after it was made whole. */
        const val DEM_MAX_AGE_MS = 365L * 24 * 3600 * 1000
    }
}

/** T443g: where a wanted cell stands ([CellProgress.status]). */
enum class CellState {
    /** The wanted tiles are held and the ledger has the cell made whole at the version it must carry (and young enough). */
    PRESENT,

    /**
     * Not present and not stale: no version of it made whole, or made whole at the version it must carry with the wanted
     * tiles not all held (another area's or part's mask, tiles evicted), or held with no record yet: walked.
     */
    ABSENT,

    /** Not present, and the ledger has it whole at another version, or at this one past the age rule: walked. */
    STALE,

    /** Not present, and its record at the version it must carry failed in [CellProgress.HOLD_BACK_RUNS] runs: not walked. */
    HELD_BACK;

    val key: String get() = name.lowercase().replace('_', '-')
}

/**
 * T443g: one wanted cell's standing. [wanted] is the mask the walk wants of it (the area's, or a part's cut of it), [held]
 * the tiles of it present at the version it must carry ([HeldTiles]), [record] the ledger's record at that version (null
 * when none). [missing] is what a walk fetches: the wanted tiles not held (0 for a cell whose tiles are all held but whose
 * record is missing: the walk records it and fetches nothing).
 */
data class CellStatus(val key: CellKey, val wanted: Long, val held: Long, val state: CellState, val record: CellRecord?) {
    val missing: Long get() = wanted and held.inv()
    val wantedTiles: Int get() = wanted.countOneBits()
    val missingTiles: Int get() = missing.countOneBits()
    val failures: Int get() = record?.failures ?: 0

    /** The tiles to fetch as a [CellMask] (the tiles of [missing]). */
    fun toFetch(): CellMask = CellMask(key, missing)

    fun json(): Map<String, Any?> = linkedMapOf(
        "cell" to key.toString(), "state" to state.key, "wanted" to wantedTiles, "missing" to missingTiles, "failures" to failures,
        "version" to record?.version, "fetchedAt" to record?.fetchedAtMs?.takeIf { it > 0 },
    )
}

/**
 * T443g (ADR 0060, build step 3; T443b's pure part): a download's progress by cell. [wanted] is what the walk wants (an
 * area's or a part's manifest as cells, [AreaManifest.cells]); [held] the tiles present in the store, [ledger] the cells'
 * facts and [freshness] the version each must carry. Pure: nothing here reads a file or a clock.
 *
 * **Wanted minus present** (ADR 0060: "resume is wanted minus present at every start"). A cell is [CellState.PRESENT] when
 * its wanted mask is held (`wanted and not held` is 0) and the ledger has a record at the version the cell must carry with
 * a fetched-at (the mask was made whole; 0 is never) not past [CellFreshness.maxAgeMs]. Both are needed: the index alone
 * cannot tell a version made whole from one half fetched, and the ledger alone is per cell, not per area, so a record
 * written when another area (or another part) made its own mask whole says nothing of this one's. Else it is
 * [CellState.HELD_BACK] when that record's failures reached [HOLD_BACK_RUNS], [CellState.STALE] when the ledger has it whole
 * at another version (or at this one past the age rule), and [CellState.ABSENT] otherwise.
 *
 * **Parts** (ADR 0074; the specification's §8): a part's manifest ([AreaParts.manifest]) cuts the masks of the cells its
 * edge crosses, so a part's progress is over its own share of those cells, and a whole area's progress over the whole
 * mask: a cell crossed by a part edge is present for the area only once the area's mask in it is held, whichever part
 * fetched which tiles. The cap still counts tiles ([AreaManifest.vectorTileCount], [AreaParts]): cells change the order of
 * the walk, never what is planned.
 *
 * **The walk** ([toFetch], [next]) is [Cells.ORDER] (shallow zooms first, `dem` before `osm`, then one stable spatial
 * position), so `(z, route, source, position)` of the last cell done names everything before it. [next] also takes the
 * store-wide ranker's order ([RefreshPlan.order], T443i) and walks a held-back cell once in an automatic run. A z7 roads row (T434) is
 * below [Cells.MIN_CELL_ZOOM], so each of its tiles is its own cell.
 *
 * **Failures** (ADR 0060's Failures): a run that tried a cell and could not make its mask whole appends [failed] once for
 * that run (never once per tile); three such runs hold the cell back ([HOLD_BACK_RUNS]), and it is no longer walked until a
 * success ([completed], failures 0) or Retry ([retried]). The resume's own count toward its `MAX_FAILURES` is runs that
 * completed no cell ([runsWithoutCell]).
 */
class CellProgress(
    val wanted: CellSet,
    private val held: HeldTiles,
    private val ledger: CellLedgerView,
    val freshness: CellFreshness = CellFreshness(),
) {
    /** The standing of [cell] (a cell of [wanted], or any mask the caller wants judged). */
    fun status(cell: CellMask): CellStatus {
        val key = cell.key
        val version = freshness.version(key)
        val have = held.mask(key) and cell.mask
        val records = ledger.records(key)
        val rec = records.lastOrNull { it.version == version }
        val maxAge = freshness.maxAgeMs(key)
        val whole = rec != null && rec.fetchedAtMs > 0
        val young = whole && (maxAge == null || freshness.nowMs - rec!!.fetchedAtMs <= maxAge)
        val state = when {
            young && (cell.mask and have.inv()) == 0L -> CellState.PRESENT
            rec != null && rec.failures >= HOLD_BACK_RUNS -> CellState.HELD_BACK
            (whole && !young) || records.any { it.version != version && it.fetchedAtMs > 0 } -> CellState.STALE
            else -> CellState.ABSENT
        }
        return CellStatus(key, cell.mask, have, state, rec)
    }

    /** The standing of [key]'s wanted mask; null when [wanted] holds none of it. */
    fun status(key: CellKey): CellStatus? = wanted.mask(key).takeIf { it != 0L }?.let { status(CellMask(key, it)) }

    /** Every wanted cell's standing, in the walk's order. */
    fun statuses(): Sequence<CellStatus> = wanted.walk().map { status(it) }

    /** Wanted minus present, in the walk's order: the [CellState.ABSENT] and [CellState.STALE] cells (held back ones are not walked). */
    fun toFetch(): Sequence<CellStatus> = statuses().filter { it.state == CellState.ABSENT || it.state == CellState.STALE }

    /**
     * The next cell to walk after [after] in [order] (null: from the start), or null when none is left. [order] is [Cells.ORDER]
     * by default, or the store-wide ranker's ([RefreshPlan.order], T443i), which must be a total order over keys (ties broken
     * by [Cells.ORDER]) so that [after] names everything before it.
     *
     * A held-back cell is skipped unless [heldBackTried] is given (T443i, ADR 0060's Failures as amended 2026-12-05: "a
     * held-back cell is retried once per automatic run"): in an automatic run the caller passes the held-back cells it has
     * already tried in that run, and a held-back cell not among them is walked; the caller adds it once tried, so a re-walk in
     * the same run passes it by. A tapped download, Update and a resume pass null (Retry, [retried], is how a tap clears it).
     */
    fun next(after: CellKey? = null, order: Comparator<CellKey> = Cells.ORDER, heldBackTried: Set<CellKey>? = null): CellStatus? {
        val cells = walkIn(order)
        // The first cell past [after] by binary search: a walk asks once a cell, so a scan from the start would be quadratic.
        var lo = 0
        var hi = cells.size
        if (after != null) while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (order.compare(cells[mid].key, after) <= 0) lo = mid + 1 else hi = mid
        }
        for (i in lo until cells.size) {
            val s = status(cells[i])
            if (walked(s, heldBackTried)) return s
        }
        return null
    }

    /** [s] is walked: absent or stale, or held back in an automatic run that has not tried it yet ([next]). */
    private fun walked(s: CellStatus, heldBackTried: Set<CellKey>?): Boolean = when (s.state) {
        CellState.ABSENT, CellState.STALE -> true
        CellState.HELD_BACK -> heldBackTried != null && s.key !in heldBackTried
        CellState.PRESENT -> false
    }

    /**
     * The wanted cells sorted by [order], kept for the last order asked (a walk asks [next] once a cell with the same order).
     * One walker at a time: not safe for [next] from several threads.
     */
    private var sorted: Pair<Comparator<CellKey>, List<CellMask>>? = null

    private fun walkIn(order: Comparator<CellKey>): List<CellMask> {
        sorted?.let { (o, cells) -> if (o === order) return cells }
        val cells = wanted.walk().toMutableList()
        if (order !== Cells.ORDER) cells.sortWith { a, b -> order.compare(a.key, b.key) } // the set already walks in Cells.ORDER
        sorted = order to cells
        return cells
    }

    /** The tiles to fetch, as cells: [toFetch]'s missing masks (a cell with nothing missing is left out). */
    fun missing(): CellSet {
        val b = CellSet.Builder()
        for (s in toFetch()) b.add(s.key, s.missing)
        return b.build()
    }

    /** The cells held back (failing in [HOLD_BACK_RUNS] runs), in the walk's order. */
    fun heldBack(): List<CellStatus> = statuses().filter { it.state == CellState.HELD_BACK }.toList()

    /**
     * The wanted cells present whose record was made whole at or after [sinceMs]: how a run (or a run cut off by a kill,
     * read at the next start) tells whether it completed a cell ([runsWithoutCell]).
     */
    fun completedSince(sinceMs: Long): Int = statuses().count { it.state == CellState.PRESENT && it.record!!.fetchedAtMs >= sinceMs }

    /** The counts by state, cells and tiles. */
    fun summary(): Summary {
        var present = 0; var absent = 0; var stale = 0; var heldBack = 0
        var tiles = 0L; var tilesPresent = 0L; var tilesMissing = 0L
        for (s in statuses()) {
            when (s.state) {
                CellState.PRESENT -> { present++; tilesPresent += s.wantedTiles }
                CellState.ABSENT -> absent++
                CellState.STALE -> stale++
                CellState.HELD_BACK -> heldBack++
            }
            tiles += s.wantedTiles
            if (s.state == CellState.ABSENT || s.state == CellState.STALE) tilesMissing += s.missingTiles
        }
        return Summary(present + absent + stale + heldBack, present, absent, stale, heldBack, tiles, tilesPresent, tilesMissing)
    }

    /**
     * [cells] wanted: [present], [absent], [stale], [heldBack]; [tiles] wanted, [tilesPresent] in present cells, [tilesMissing]
     * to fetch in the cells walked.
     */
    data class Summary(
        val cells: Int, val present: Int, val absent: Int, val stale: Int, val heldBack: Int,
        val tiles: Long, val tilesPresent: Long, val tilesMissing: Long,
    ) {
        /** Every wanted cell present. */
        val complete: Boolean get() = present == cells

        fun json(): Map<String, Any?> = linkedMapOf(
            "cells" to cells, "present" to present, "absent" to absent, "stale" to stale, "heldBack" to heldBack,
            "tiles" to tiles, "tilesPresent" to tilesPresent, "tilesMissing" to tilesMissing, "complete" to complete,
        )
    }

    companion object {
        /** ADR 0060's Failures: a cell failing in this many runs is held back. */
        const val HOLD_BACK_RUNS = 3

        /** The progress of [manifest]'s tiles from [source] (a part's manifest walks its own cut of the cells). */
        fun of(manifest: AreaManifest, source: String, held: HeldTiles, ledger: CellLedgerView, freshness: CellFreshness = CellFreshness()): CellProgress =
            CellProgress(manifest.cells(source), held, ledger, freshness)

        /** The record to append when [key]'s mask was made whole at [version] at [nowMs]: failures cleared. */
        fun completed(key: CellKey, version: String, nowMs: Long): CellRecord = CellRecord(key, version, nowMs, failures = 0)

        /**
         * The record to append when a run tried [key] at [version] and could not make its mask whole, once a run. [prev] is
         * the live record of that key and version ([CellLedgerView.record]; null when none): its fetched-at and reserved fields
         * are kept and its failures counted on.
         */
        fun failed(prev: CellRecord?, key: CellKey, version: String): CellRecord {
            require(prev == null || prev.id == (key to version)) { "record $prev is not of $key @$version" }
            return CellRecord(key, version, prev?.fetchedAtMs ?: 0L, (prev?.failures ?: 0) + 1, listingId = prev?.listingId, tileHashes = prev?.tileHashes)
        }

        /** Retry (T443e): [prev] with its failures cleared, so the cell is walked again. */
        fun retried(prev: CellRecord): CellRecord =
            CellRecord(prev.key, prev.version, prev.fetchedAtMs, 0, listingId = prev.listingId, tileHashes = prev.tileHashes)

        /**
         * The resume's count toward its `MAX_FAILURES` after a run (ADR 0060: "`MAX_FAILURES` counts runs that completed no
         * cell"): 0 once [cellsCompleted] is any, [prev] unchanged for a run the network cut off ([cutByNetwork], as today's
         * rule keeps), else one more.
         */
        fun runsWithoutCell(prev: Int, cellsCompleted: Int, cutByNetwork: Boolean = false): Int = when {
            cellsCompleted > 0 -> 0
            cutByNetwork -> prev
            else -> prev + 1
        }
    }
}
