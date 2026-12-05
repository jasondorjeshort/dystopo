package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T443g (ADR 0060, build step 3): the walk by cell and resume as wanted minus present ([CellProgress], [AreaManifest.walkCells]). */
class CellProgressTest {
    private val src = "10.0.2.2_8765"
    private val dem = AreaManifest.ROUTE_DEM
    private val osm = AreaManifest.ROUTE_OSM
    private val now = 1_764_000_000_000L
    private val current = mapOf(dem to "d2", osm to "o2")

    /** A box at Rainier (public) at [minZoom]..[maxZoom], elevation and vector. */
    private fun rainier(minZoom: Int = 8, maxZoom: Int = 12): AreaManifest {
        val area = AreaOfInterest(AreaShape.Box(-121.86, 46.78, -121.66, 46.93), minZoom, maxZoom, "rainier")
        return AreaManifest(area.id, "rainier", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, area.minZoom..area.maxZoom, area.minZoom..area.maxZoom))
    }

    /** The ring of [AreaPartsTest] (public, around Rainier), large enough to cut into parts at small figures. */
    private fun ring(halfDeg: Double): AreaManifest {
        val lat = 46.853
        val lon = -121.76
        val area = AreaOfInterest(
            AreaShape.Polygon(listOf(listOf(AreaPoint(lat - halfDeg, lon - halfDeg), AreaPoint(lat - halfDeg, lon + halfDeg), AreaPoint(lat + halfDeg * 0.7, lon + halfDeg * 0.4), AreaPoint(lat + halfDeg, lon - halfDeg)))),
            10, 14, "ring", 12,
        )
        return AreaManifest(area.id, "ring", area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, 10..12, 10..14))
    }

    /** The records a walk appends when every cell of [cells] was made whole at [versions] at [at]. */
    private fun completedAll(cells: CellSet, versions: Map<String, String>, at: Long) =
        cells.walk().map { CellProgress.completed(it.key, versions.getValue(it.key.route), at) }.toList()

    @Test
    fun theCellWalkVisitsEveryTileOfTheManifestOnceInCellsOrder() {
        for (m in listOf(rainier(), rainier(6, 14), ring(0.3))) {
            val cells = m.walkCells(src).toList()
            val keys = cells.map { it.key }
            assertEquals(keys.sortedWith(Cells.ORDER), keys, "Cells' order")
            assertEquals(keys.size, keys.toSet().size, "each cell once")
            val seen = HashSet<String>()
            for (c in cells) c.forEachTile { x, y -> assertTrue(seen.add("${c.key.route}/${c.key.z}/$x/$y"), "tile ${c.key.route}/${c.key.z}/$x/$y twice") }
            val rows = HashSet<String>()
            for (r in m.walk()) for (x in r.x0..r.x1) rows += "${r.route}/${r.z}/$x/${r.y}"
            assertEquals(rows, seen, "the same tiles as the walk by row")
            assertEquals(m.tileCount, seen.size)
            // The cap counts tiles: the cells' vector bits are the manifest's vector count.
            assertEquals(m.vectorTileCount.toLong(), cells.filter { it.key.route == osm }.sumOf { it.tiles.toLong() })
            assertEquals(keys, AreaManifest.walkCells(src, m.items.filterIsInstance<TilesItem>()).map { it.key }.toList())
        }
    }

    @Test
    fun aZoomSevenRoadsRowsTilesAreEachACell() {
        val area = assertNotNull(RoadsLayer.roadsArea(assertNotNull(Countries.byCode("CHE"))))
        val m = AreaManifest(area.id, area.name ?: area.id, area, AreaManifest.STATUS_READY, AreaManifest.tileItems(area, null, 7..7, margin = RoadsLayer.MARGIN))
        val cells = m.walkCells(src).toList()
        assertTrue(cells.isNotEmpty())
        assertEquals(m.tileCount, cells.size, "one cell a tile")
        for (c in cells) {
            assertEquals(7, c.key.z)
            assertEquals(1, c.key.side)
            assertEquals(1, c.tiles)
            assertTrue(c.whole)
        }
        // Half the row fetched: progress counts the tiles as cells, and the rest walks in order.
        val held = CellSet.Builder().apply { cells.take(cells.size / 2).forEach { add(it) } }.build()
        val p = CellProgress.of(m, src, HeldTiles.of(held), CellLedgerView.of(completedAll(held, current, now)), CellFreshness(current))
        val s = p.summary()
        assertEquals(cells.size / 2, s.present)
        assertEquals(cells.size - cells.size / 2, s.absent)
        assertEquals(cells[cells.size / 2].key, p.next()?.key)
    }

    @Test
    fun wantedMinusPresentOverPresentAbsentAndStaleCells() {
        val m = rainier()
        val wanted = m.cells(src)
        val all = wanted.walk().toList()
        assertTrue(all.size > 8, "${all.size} cells")
        val present = all.filterIndexed { i, _ -> i % 4 == 0 }
        val stale = all.filterIndexed { i, _ -> i % 4 == 1 }
        val heldNoRecord = all.filterIndexed { i, _ -> i % 4 == 2 }
        // Held: the present cells' tiles at the current version, and the third group's (fetched before any record).
        val held = CellSet.Builder().apply { (present + heldNoRecord).forEach { add(it) } }.build()
        val old = mapOf(dem to "d1", osm to "o1")
        val records = present.map { CellProgress.completed(it.key, current.getValue(it.key.route), now) } +
            stale.map { CellProgress.completed(it.key, old.getValue(it.key.route), now - 1000) }
        val p = CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(records), CellFreshness(current, now))

        for (c in present) assertEquals(CellState.PRESENT, p.status(c).state, "${c.key}")
        for (c in stale) assertEquals(CellState.STALE, p.status(c).state, "${c.key}")
        for (c in heldNoRecord) {
            val s = p.status(c)
            assertEquals(CellState.ABSENT, s.state, "held tiles with no record are not present: ${c.key}")
            assertEquals(0L, s.missing, "nothing to fetch, only to record")
        }
        for (c in all.filterIndexed { i, _ -> i % 4 == 3 }) assertEquals(CellState.ABSENT, p.status(c).state)

        // Wanted minus present: every cell but the present ones, in the walk's order; the tiles to fetch leave the held ones out.
        val presentSet = CellSet.Builder().apply { present.forEach { add(it) } }.build()
        assertEquals(Cells.minus(wanted, presentSet).walk().map { it.key }.toList(), p.toFetch().map { it.key }.toList())
        assertEquals(Cells.minus(wanted, held), p.missing())
        val s = p.summary()
        assertEquals(all.size, s.cells)
        assertEquals(present.size, s.present)
        assertEquals(stale.size, s.stale)
        assertEquals(all.size - present.size - stale.size, s.absent)
        assertEquals(m.tileCount.toLong(), s.tiles)
        assertEquals(present.sumOf { it.tiles.toLong() }, s.tilesPresent)
        assertEquals(p.missing().tileCount, s.tilesMissing)
        assertFalse(s.complete)

        // A record at the current version whose tiles are not all held (another area made its own mask whole) is absent.
        val partHeld = CellSet.Builder().apply { add(present[0].key, present[0].mask and (present[0].mask - 1)) }.build()
        if (present[0].tiles > 1) {
            val q = CellProgress(wanted, HeldTiles.of(partHeld), CellLedgerView.of(records), CellFreshness(current, now))
            assertEquals(CellState.ABSENT, q.status(present[0]).state)
            assertEquals(1, q.status(present[0]).missingTiles)
        }

        // Everything held and recorded: complete, nothing next.
        val done = CellProgress(wanted, HeldTiles.of(wanted), CellLedgerView.of(completedAll(wanted, current, now)), CellFreshness(current, now))
        assertTrue(done.summary().complete)
        assertNull(done.next())
        assertTrue(done.missing().isEmpty)
    }

    @Test
    fun theAgeRuleForAnUnversionedSourceIsTheCallersChoice() {
        val m = rainier()
        val wanted = m.cells(src)
        val fetched = now - CellFreshness.VECTOR_MAX_AGE_MS - 1
        val ledger = CellLedgerView.of(wanted.walk().map { CellProgress.completed(it.key, "", fetched) }.toList())
        val resume = CellProgress(wanted, HeldTiles.of(wanted), ledger, CellFreshness(nowMs = now))
        assertTrue(resume.summary().complete, "a resume fetches what is missing, not what is old")
        val refresh = CellProgress(wanted, HeldTiles.of(wanted), ledger, CellFreshness(nowMs = now, byAge = true))
        val s = refresh.statuses().toList()
        assertTrue(s.filter { it.key.route == osm }.all { it.state == CellState.STALE }, "vector past 30 days")
        assertTrue(s.filter { it.key.route == dem }.all { it.state == CellState.PRESENT }, "elevation within 365 days")
        // A versioned route ignores the age rule.
        val versioned = CellLedgerView.of(wanted.walk().map { CellProgress.completed(it.key, current.getValue(it.key.route), fetched - CellFreshness.DEM_MAX_AGE_MS) }.toList())
        assertTrue(CellProgress(wanted, HeldTiles.of(wanted), versioned, CellFreshness(current, now, byAge = true)).summary().complete)
    }

    @Test
    fun threeFailingRunsHoldACellBackAndALaterSuccessClearsIt() {
        val m = rainier()
        val wanted = m.cells(src)
        val all = wanted.walk().toList()
        val bad = all[1]
        val version = current.getValue(bad.key.route)
        val journal = ArrayList<CellRecord>()
        fun progress(held: CellSet = CellSet.EMPTY) = CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(journal), CellFreshness(current, now))

        repeat(CellProgress.HOLD_BACK_RUNS) { run ->
            assertEquals(CellState.ABSENT, progress().status(bad).state, "run $run: still walked")
            assertEquals(bad.key, progress().next(all[0].key)?.key)
            journal += CellProgress.failed(CellLedgerView.of(journal).record(bad.key, version), bad.key, version)
        }
        val p = progress()
        val s = p.status(bad)
        assertEquals(CellState.HELD_BACK, s.state)
        assertEquals(3, s.failures)
        assertEquals(listOf(bad.key), p.heldBack().map { it.key })
        assertFalse(p.toFetch().any { it.key == bad.key }, "a held back cell is not walked")
        assertEquals(all[2].key, p.next(all[0].key)?.key, "the walk goes past it")
        assertEquals(0L, p.missing().mask(bad.key))
        assertEquals(1, p.summary().heldBack)

        // Retry clears the failures: walked again.
        val retried = journal + CellProgress.retried(journal.last())
        assertEquals(CellState.ABSENT, CellProgress(wanted, HeldTiles.NONE, CellLedgerView.of(retried), CellFreshness(current, now)).status(bad).state)

        // A later success (the next automatic refresh tries once) clears it: present, failures 0.
        journal += CellProgress.completed(bad.key, version, now + 10)
        val after = progress(CellSet.Builder().add(bad).build())
        assertEquals(CellState.PRESENT, after.status(bad).state)
        assertEquals(0, after.status(bad).failures)
        assertTrue(after.heldBack().isEmpty())

        // A cell whose old version failed is not held back at the new version: failures count per version.
        val v1 = CellLedgerView.of(List(3) { i -> CellRecord(bad.key, "old", 0L, i + 1) })
        assertEquals(CellState.ABSENT, CellProgress(wanted, HeldTiles.NONE, v1, CellFreshness(current, now)).status(bad).state)
        // A present cell stays present whatever its failures (another area's larger mask failed in it).
        val failedAfterWhole = CellLedgerView.of(listOf(CellRecord(bad.key, version, now, 5)))
        assertEquals(CellState.PRESENT, CellProgress(wanted, HeldTiles.of(wanted), failedAfterWhole, CellFreshness(current, now)).status(bad).state)
        // The failure record keeps the fetched-at it had, and refuses another key's record.
        assertEquals(now, CellProgress.failed(CellRecord(bad.key, version, now, 1), bad.key, version).fetchedAtMs)
        assertTrue(runCatching { CellProgress.failed(CellRecord(all[0].key, version, now), bad.key, version) }.isFailure)
    }

    @Test
    fun aRunCompletingNoCellCountsAndOneCompletingACellResetsTheCount() {
        var runs = 0
        runs = CellProgress.runsWithoutCell(runs, cellsCompleted = 0)
        runs = CellProgress.runsWithoutCell(runs, cellsCompleted = 0)
        assertEquals(2, runs)
        assertEquals(2, CellProgress.runsWithoutCell(runs, cellsCompleted = 0, cutByNetwork = true), "a run the network cut off does not count")
        assertEquals(0, CellProgress.runsWithoutCell(runs, cellsCompleted = 1), "a cell completed resets it")
        assertEquals(0, CellProgress.runsWithoutCell(runs, cellsCompleted = 3, cutByNetwork = true))

        // How a run tells: the cells made whole since it started, read from the ledger (also after a kill, at the next start).
        val m = rainier()
        val wanted = m.cells(src)
        val all = wanted.walk().toList()
        val start = now
        val before = all.take(3).map { CellProgress.completed(it.key, current.getValue(it.key.route), start - 5000) }
        val during = all.drop(3).take(2).map { CellProgress.completed(it.key, current.getValue(it.key.route), start + 100) }
        val held = CellSet.Builder().apply { all.take(5).forEach { add(it) } }.build()
        val quiet = CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(before), CellFreshness(current, start))
        assertEquals(0, quiet.completedSince(start))
        assertEquals(1, CellProgress.runsWithoutCell(0, quiet.completedSince(start)))
        val busy = CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(before + during), CellFreshness(current, start))
        assertEquals(2, busy.completedSince(start))
        assertEquals(0, CellProgress.runsWithoutCell(4, busy.completedSince(start)))
        // Failures alone are no progress.
        val failing = before + all.drop(5).take(2).map { CellProgress.failed(null, it.key, current.getValue(it.key.route)) }
        assertEquals(0, CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(failing), CellFreshness(current, start)).completedSince(start))
    }

    @Test
    fun aCellCrossedByAPartEdgeIsWholeWhenTheAreasMaskInItIsPresent() {
        val m = ring(0.3)
        val cut = AreaParts.cut(m, 60, Long.MAX_VALUE)
        assertTrue(cut.count >= 3, "${cut.count} parts")
        val parts = (0 until cut.count).map { cut.manifest(m, it).cells(src) }
        val area = m.cells(src)
        // The parts' masks are disjoint and their union is the area's.
        assertEquals(area, Cells.union(parts))
        for (i in parts.indices) for (j in i + 1 until parts.size) {
            parts[i].forEach { c -> assertEquals(0L, c.mask and parts[j].mask(c.key), "${c.key} in parts $i and $j") }
        }
        // A cell crossed by the edge between part 0 and a later part.
        val crossed = parts[0].walk().first { c -> parts.drop(1).any { it.mask(c.key) != 0L } }
        val other = parts.indexOfFirst { it !== parts[0] && it.mask(crossed.key) != 0L }
        assertTrue(other > 0)
        assertTrue(crossed.mask != area.mask(crossed.key), "part 0 holds a cut of the cell")

        // Part 0 walked to its end: each of its cells made whole for part 0's mask, recorded.
        val journal = ArrayList(completedAll(parts[0], current, now))
        var held = parts[0]
        fun progress(want: CellSet) = CellProgress(want, HeldTiles.of(held), CellLedgerView.of(journal), CellFreshness(current, now))
        assertTrue(progress(parts[0]).summary().complete, "part 0 is done")
        val areaNow = progress(area).status(crossed.key)!!
        assertEquals(CellState.ABSENT, areaNow.state, "the area's mask in the crossed cell is not all held")
        assertEquals(area.mask(crossed.key) and crossed.mask.inv(), areaNow.missing, "what is missing is the later parts' share")
        val otherNow = progress(parts[other]).status(crossed.key)!!
        assertEquals(CellState.ABSENT, otherNow.state, "a record made whole for part 0 says nothing of the other part's share")
        assertEquals(parts[other].mask(crossed.key), otherNow.wanted)
        assertEquals(otherNow.wanted, otherNow.missing)

        // Every other part walked: the area is whole, the crossed cell present.
        for (k in 1 until parts.size) {
            journal += completedAll(parts[k], current, now + k)
            held = Cells.union(held, parts[k])
        }
        assertEquals(CellState.PRESENT, progress(area).status(crossed.key)!!.state)
        assertTrue(progress(area).summary().complete)
        // The cap still counts tiles: each part's cells hold its manifest's vector tiles.
        for (k in parts.indices) assertEquals(cut.tiles(k).toLong(), parts[k].walk().filter { it.key.route == osm }.sumOf { it.tiles.toLong() })
    }

    @Test
    fun theNextCellFollowsTheWalksOrder() {
        val m = rainier()
        val wanted = m.cells(src)
        val all = wanted.walk().toList()
        val held = CellSet.Builder().apply { listOf(0, 2, 3).forEach { add(all[it]) } }.build()
        val p = CellProgress(wanted, HeldTiles.of(held), CellLedgerView.of(completedAll(held, current, now)), CellFreshness(current, now))
        assertEquals(all[1].key, p.next()?.key)
        assertEquals(all[4].key, p.next(all[1].key)?.key, "present cells are passed")
        assertEquals(all[4].key, p.next(all[2].key)?.key, "after a key that is present")
        assertNull(p.next(all.last().key))
        assertNull(p.status(CellKey(src, osm, 3, 0, 0)), "a cell not wanted has no standing")
        assertEquals(p.toFetch().first().key, p.next()?.key)
    }

    @Test
    fun theLedgerViewResolvesAsTheJournalReads() {
        val k = CellKey(src, osm, 12, 81, 178)
        val view = CellLedgerView.of(
            listOf(
                CellRecord(k, "o1", 100), CellRecord(k, "o2", 0, 1), CellRecord(k, "o2", 200),
                CellRecord(k, "o0", 50), CellRecord(k, "o0", 0, removed = true),
            ),
        )
        assertEquals(setOf("o1", "o2"), view.records(k).map { it.version }.toSet(), "two versions stand together; a removed one is gone")
        assertEquals(CellRecord(k, "o2", 200), view.record(k, "o2"), "a later record replaces the earlier whole")
        assertNull(view.record(k, "o0"))
        assertTrue(CellLedgerView.EMPTY.records(k).isEmpty())
        // Read back through the codec: the same view.
        val sink = ByteArrayLedgerSink()
        CellLedgerFormat.writeHeader(sink)
        val written = listOf(CellRecord(k, "o1", 100), CellRecord(k, "o2", 200, 2))
        written.forEach { CellLedgerFormat.append(sink, it) }
        val read = ArrayList<CellRecord>()
        CellLedgerFormat.read(ByteArrayLedgerSource(sink.toByteArray())) { read += it }
        assertEquals(2, CellLedgerView.of(read).record(k, "o2")!!.failures)
    }

    @Test
    fun nextWalksInTheOrderGivenAndAHeldBackCellOnceAnAutomaticRun() {
        // T443i: the ranker's order (here: deepest first, the reverse of Cells' order) drives the walk; `after` names what is done.
        val m = rainier(10, 12)
        val all = m.walkCells(src).toList()
        val p = CellProgress.of(m, src, HeldTiles.NONE, CellLedgerView.EMPTY, CellFreshness(current))
        val reverse = Comparator<CellKey> { a, b -> Cells.ORDER.compare(b, a) }
        val walked = generateSequence(p.next(order = reverse)) { p.next(it.key, reverse) }.map { it.key }.toList()
        assertEquals(all.map { it.key }.reversed(), walked)
        assertEquals(all.map { it.key }, generateSequence(p.next()) { p.next(it.key) }.map { it.key }.toList(), "Cells.ORDER by default")
        // A held-back cell: skipped by a tap or a resume (null), walked once in an automatic run (the caller records it tried).
        val bad = all[1].key
        val ledger = CellLedgerView.of(listOf(CellRecord(bad, current.getValue(bad.route), 0L, CellProgress.HOLD_BACK_RUNS)))
        val q = CellProgress.of(m, src, HeldTiles.NONE, ledger, CellFreshness(current))
        assertEquals(all[2].key, q.next(all[0].key)?.key)
        val tried = HashSet<CellKey>()
        val auto = q.next(all[0].key, heldBackTried = tried)
        assertEquals(bad, auto?.key)
        assertEquals(CellState.HELD_BACK, auto?.state)
        tried += bad
        assertEquals(all[2].key, q.next(all[0].key, heldBackTried = tried)?.key, "once a run")
        assertEquals(all.size - 1, generateSequence(q.next()) { q.next(it.key) }.count())
    }
}
