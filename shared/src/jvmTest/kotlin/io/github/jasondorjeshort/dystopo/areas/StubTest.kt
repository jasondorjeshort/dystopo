package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §3, D4): the stubs under the old names. Each has no `area` (so v0.1.53's `Record.parse`
 * keeps it opaque) and every key of the list the old `opaqueOf` reads; the pins a v0.1.53 build makes of a stub's box and
 * `versions` answer `holds` (the question its `dropUnheld` asks before deleting a tile at a version the source no longer
 * serves) over every tile of the want's cover, which fails with `versions` left out. T466: the cover's tiles, not the want's
 * whole cells: the rest of a whole cell outside the stub's box is not pinned by a downgraded build (the coordinator's open
 * choice, T466's report). And the import's rules over stubs: an
 * unreadable store adopts every stub; an orphan stub is adopted only when not older than the store; a file a v0.1.53 build
 * rewrote imports its new records and removes the wants whose stubs it dropped.
 */
class StubTest {
    private val migrated = WantFixtures.migrate("v0.1.53")
    private val stubs: List<Map<String, Any?>> = (MiniJson.parseObject(migrated.siblingText)["areas"] as List<*>).map {
        @Suppress("UNCHECKED_CAST")
        it as Map<String, Any?>
    }

    @Test
    fun eachStubHasNoAreaAndEveryKeyAndTheOldReaderKeepsItOpaque() {
        val stubbed = migrated.store.wants.filter { WantStubs.stubbed(it) }
        assertEquals(14, stubbed.size) // every want but the six packs' own
        assertEquals(stubbed.map { it.contentId }, stubs.map { it["id"] })
        assertEquals("{\"version\":1,\"areas\":[]}", migrated.mainText)
        assertEquals(1L, MiniJson.parseObject(migrated.siblingText)[WantStubs.SAVE_COUNT])
        for (s in stubs) {
            assertTrue("area" !in s, "${s["name"]}")
            for (k in WantStubs.KEYS) assertTrue(k in s, "${s["name"]} lacks $k")
            assertTrue(s["id"].toString().first() in "ac") // a content id, never a local id
            val old = AreaRecord.parse(s) // the old reader's parse
            assertNotNull(old.opaque, "${s["name"]}")
            assertTrue(old.stub)
        }
        // A want holding two version maps writes two stubs, the second naming the first.
        val w = stubbed.first { it.versions.isNotEmpty() }
        val two = WantStubs.of(w, listOf(w.versions, mapOf("10.0.2.2_8765" to mapOf("dem" to "best-v1.0000", "osm" to "20261001"))))
        assertEquals(listOf(w.contentId, "${w.contentId}.2"), two.map { it["id"] })
        assertEquals(w.contentId, two[1][WantStubs.STUB_OF])
    }

    /**
     * The pins v0.1.53 builds of [stub] (its `opaqueOf` box at its zooms, the record's versions) hold every tile of [w]'s cover
     * ([WantUnion.coverOf], its manifest's tiles; T466: not the whole cells, see [aStubsBoxDoesNotPinTheRestOfAWholeCell]) at
     * the stub's versions.
     */
    private fun assertStubHolds(w: Want, stub: Map<String, Any?>): Int {
        val old = AreaRecord.parse(stub)
        val pins = AreaPins(listOf(AreaPins.cover(old.area)), listOf(old.versions), listOf(null)) // an opaque record has no cap
        var tiles = 0
        for ((source, names) in w.versions) {
            val mask = WantUnion(source, demMinZoom = 6).coverOf(w)
            for (name in listOf(AreaManifest.ROUTE_DEM, AreaManifest.ROUTE_OSM)) {
                val v = names[name]?.takeIf { it.isNotEmpty() } ?: continue // a source with no version is never dropped
                for (z in mask.zooms(source, name)) for ((x, y) in mask.tiles(source, name, z).tiles()) {
                    // The source's current version has moved past v; the tile at v is kept only if a pin holds it.
                    assertTrue(pins.holds(source, name, v, z, x, y), "${w.name}: $name z$z $x/$y at $v")
                    tiles++
                }
            }
        }
        return tiles
    }

    @Test
    fun aStubsPinsHoldEveryTileOfTheWantAtItsVersionsAndFailWithoutThem() {
        var checked = 0
        var tiles = 0
        for (w in migrated.store.wants.filter { WantStubs.stubbed(it) && it.record == null && it.versions.values.any { n -> n.values.any { v -> v.isNotEmpty() } } }) {
            val stub = WantStubs.of(w).single()
            tiles += assertStubHolds(w, MiniJson.parseObject(MiniJson.encode(stub)))
            checked++
            // Without `versions` the old build would drop them.
            assertFailsWith<AssertionError> { assertStubHolds(w, MiniJson.parseObject(MiniJson.encode(stub - "versions"))) }
        }
        assertEquals(8, checked) // the areas fetched at a version: every user and trip area of the fixture but the cancelled one
        assertTrue(tiles > 1_000, "$tiles tiles")
    }

    /**
     * T466, pinned so a change to the stub's box shows here: a want's whole cells reach past its stub's box (the box with a
     * margin of one tile at each zoom), so a downgraded build does not pin those tiles and may drop them at a version its
     * source has moved past; the newer build fetches them again. Growing the stub's box to the whole cells is the open choice.
     */
    @Test
    fun aStubsBoxDoesNotPinTheRestOfAWholeCell() {
        val w = migrated.store.wants.first { WantStubs.stubbed(it) && it.record == null && it.versions.values.any { n -> n.values.any { v -> v.isNotEmpty() } } }
        val old = AreaRecord.parse(MiniJson.parseObject(MiniJson.encode(WantStubs.of(w).single())))
        val pins = AreaPins(listOf(AreaPins.cover(old.area)), listOf(old.versions), listOf(null))
        val (source, names) = w.versions.entries.first { it.value.values.any { v -> v.isNotEmpty() } }
        val u = WantUnion(source, demMinZoom = 6)
        val outside = Cells.minus(u.cellsOf(w), u.coverOf(w))
        assertTrue(outside.tileCount > 0)
        var unpinned = 0
        for (name in listOf(AreaManifest.ROUTE_DEM, AreaManifest.ROUTE_OSM)) {
            val v = names[name]?.takeIf { it.isNotEmpty() } ?: continue
            for (z in outside.zooms(source, name)) for ((x, y) in outside.tiles(source, name, z).tiles()) if (!pins.holds(source, name, v, z, x, y)) unpinned++
        }
        assertTrue(unpinned > 0, "the whole cells' tiles past the stub's box")
    }

    @Test
    fun aTruncatedStoreBesideStubsAdoptsEveryOne() {
        val text = migrated.store.encode()
        val r = WantMigration.import(text.substring(0, text.length / 2), migrated.mainText, migrated.siblingText, Random(1), WantFixtures.packFiles)
        assertTrue(r.counters.storeLost)
        assertEquals(stubs.size, r.counters.stubsAdopted)
        val adopted = r.store.wants.filter { it.record != null }
        assertEquals(stubs.map { it["id"] }.toSet(), adopted.map { it.contentId }.toSet())
        // Each is pinned by its box and versions.
        val u = WantUnion("10.0.2.2_8765", demMinZoom = 6)
        assertTrue(adopted.all { !u.cellsOf(it).isEmpty || !it.flags.keep })
        val skyline = adopted.single { it.name == "Skyline Trail loop" }
        assertEquals(migrated.store.wants.single { it.name == "Skyline Trail loop" }.versions, Want.versionsOf(skyline.record!!["versions"]))
    }

    @Test
    fun anOrphanStubIsAdoptedOnlyWhenNotOlderThanTheStore() {
        val gone = migrated.store.wants.single { it.name == "Grand Canyon rim" }
        // The store at save N+1 without the want (a Remove), the stubs still at N with it (the crash before they were written).
        val removed = migrated.store.copy(wants = migrated.store.wants - gone, saveCount = migrated.store.saveCount + 1)
        val after = WantMigration.import(removed.encode(), migrated.mainText, migrated.siblingText, Random(1), WantFixtures.packFiles)
        assertEquals(0, after.counters.stubsAdopted)
        assertEquals(1, after.counters.stubsDropped)
        assertTrue(after.store.wants.none { it.contentId == gone.contentId })
        assertTrue(MiniJson.parseObject(after.siblingText)["areas"].toString().contains(gone.contentId!!).not()) // the stubs rewritten
        // At the same save count, the stub is not older: adopted.
        val same = migrated.store.copy(wants = migrated.store.wants - gone)
        val adopted = WantMigration.import(same.encode(), migrated.mainText, migrated.siblingText, Random(1), WantFixtures.packFiles)
        assertEquals(1, adopted.counters.stubsAdopted)
        assertEquals(gone.contentId, adopted.store.wants.single { it.record != null && it.name == gone.name }.contentId)
    }

    @Test
    fun aFileTheOldBuildRewroteImportsItsNewRecordAndRemovesAWantWhoseStubItDropped() {
        // v0.1.53 rewrote areas2.json (no save count): the user removed one stub's row, and over another stub's id made a record.
        val again = WantFixtures.records("v0.1.53").single { it.name == "Grand Canyon rim" }.copy(state = "downloading", createdAt = 1_763_000_000_000L)
        val dropped = "Rainier region, finest"
        val kept = stubs.filter { it["name"] != dropped && it["id"] != again.id }
        val main = MiniJson.encode(linkedMapOf("version" to 1, "areas" to listOf(again.json())))
        val sibling = MiniJson.encode(linkedMapOf("version" to 3, "areas" to kept))
        val r = WantMigration.import(migrated.store.encode(), main, sibling, Random(1), WantFixtures.packFiles)
        assertEquals(1, r.counters.recordsRead)
        assertEquals(1, r.counters.recordsJoined) // imports one, into the want of its content
        assertEquals(1, r.counters.stubsRemoved) // removes one
        val joined = r.store.wants.single { it.contentId == again.id }
        assertEquals(migrated.store.wants.single { it.contentId == again.id }.id, joined.id)
        assertEquals("downloading", joined.progress["state"])
        assertTrue(r.store.wants.none { it.name == dropped })
        assertEquals(migrated.store.wants.size - 1, r.store.wants.size)
    }

    /**
     * T444h (the coordinator's choice of 2026-12-05): a want asked only by roads rows writes no stub (a downgraded v0.1.54 build
     * loses the row, about 28 MB a country to fetch again, instead of pinning the country's box at every depth); the user's "Main
     * roads only" area and the area in parts write theirs, as every user area does.
     */
    @Test
    fun aRoadsRowWritesNoStubAndTheUsersRoadsAreaDoes() {
        val m = WantFixtures.migrate("v0.1.54")
        val stubs54 = (MiniJson.parseObject(m.siblingText)["areas"] as List<*>).map { (it as Map<*, *>)["name"] }
        val row = m.store.wants.single { it.name == WantFixtures.ROADS_ROW }
        assertTrue(!WantStubs.stubbed(row) && WantStubs.of(row).isEmpty())
        assertTrue(WantFixtures.ROADS_ROW !in stubs54)
        assertTrue(WantFixtures.ROADS_AREA in stubs54 && WantFixtures.PARTS_RAISE in stubs54)
        assertEquals(16, stubs54.size) // v0.1.53's 14 and wave 54's two that are the user's
        // Asked by the user too (a country picked at "Main roads only" is its row), it writes one.
        assertTrue(WantStubs.stubbed(row.withAsk(Ask.USER)))
    }

    /**
     * T444c: v0.1.55's store (a drawn area at Rainier, an area kept as tiles at Paradise, the USA's roads row, an area in nine
     * parts stopped at the cap): one stub a want but the roads row's, and each stub's pins hold its want's cover at its versions.
     */
    @Test
    fun theV055StoreWritesAStubForEachAreaButTheRoadsRowAndEachHoldsItsTiles() {
        val m = WantFixtures.migrate("v0.1.55", packs = emptyList(), storedOff = emptySet())
        val names = (MiniJson.parseObject(m.siblingText)["areas"] as List<*>).map { (it as Map<*, *>)["name"] }
        assertEquals(listOf("Rainier summit", "Paradise tiles", "Around Rainier in parts"), names)
        assertTrue(m.store.wants.single { it.name == "United States of America" }.let { !WantStubs.stubbed(it) })
        var tiles = 0
        for (w in m.store.wants.filter { WantStubs.stubbed(it) }) tiles += assertStubHolds(w, MiniJson.parseObject(MiniJson.encode(WantStubs.of(w).single())))
        assertTrue(tiles > 0)
    }

    /**
     * T444h (the critic's objection 9 of 2026-12-05): the round trip through a downgrade. The import writes the stubs (none for the
     * roads row); a v0.1.54 build reads them, the user removes one row there, and it rewrites `areas2.json` without the save count;
     * the next import removes that want as the old build's Remove and keeps the roads row, whose stub was never written. Without the
     * exemption (the same row asked by the user, so it writes a stub that the old build's file then lacks) it would be removed too.
     */
    @Test
    fun aRoadsRowSurvivesTheImportAfterADowngradedBuildRewroteTheFile() {
        val first = WantFixtures.migrate("v0.1.54")
        val row = first.store.wants.single { it.name == WantFixtures.ROADS_ROW }
        // The downgraded build: the stubs are its records (each opaque); one removed; written back as AreaFiles writes them.
        val old = AreaRecordFiles.decode(first.mainText, first.siblingText).records
        assertTrue(old.isNotEmpty() && old.all { it.opaque != null })
        val removed = "Rainier region, finest"
        val left = old.filter { it.name != removed }
        val mainOld = MiniJson.encode(linkedMapOf("version" to 1, "areas" to emptyList<Any?>()))
        val siblingOld = MiniJson.encode(linkedMapOf("version" to 2, "areas" to left.map { it.json() }))
        assertEquals(null, AreaRecordFiles.decode(mainOld, siblingOld).saveCount)
        val back = WantMigration.import(first.store.encode(), mainOld, siblingOld, Random(3), WantFixtures.packFiles, setOf("glacier-waterton"))
        assertEquals(1, back.counters.stubsRemoved)
        assertTrue(back.store.wants.none { it.name == removed })
        val kept = back.store.wants.single { it.name == WantFixtures.ROADS_ROW }
        assertEquals(row.id, kept.id)
        assertEquals(listOf(Ask.roads()), kept.asks)
        assertEquals(row.contentId, kept.contentId)
        assertEquals(first.store.wants.size - 1, back.store.wants.size)
        // And the store's next stubs again write none for it; a second import over them changes nothing.
        val again = WantMigration.import(back.store.encode(), back.mainText, back.siblingText, Random(4), WantFixtures.packFiles, setOf("glacier-waterton"))
        assertEquals(0, again.counters.stubsRemoved + again.counters.stubsAdopted + again.counters.stubsDropped)
        assertEquals(back.store.wants.map { it.id }, again.store.wants.map { it.id })
        // Without the exemption: the row asked by the user writes a stub, which the old build's file lacks, so that import removes it.
        val asUser = first.store.copy(wants = first.store.wants.map { if (it.id == row.id) it.withAsk(Ask.USER) else it })
        val lost = WantMigration.import(asUser.encode(), mainOld, siblingOld, Random(3), WantFixtures.packFiles, setOf("glacier-waterton"))
        assertEquals(2, lost.counters.stubsRemoved)
        assertTrue(lost.store.wants.none { it.id == row.id })
    }
}
