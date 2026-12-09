package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.routing.RoadsRow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T444: the hand-written v0.1.53 store (`commonTest/resources/areas/areas-v0.1.53.json` and `areas2-v0.1.53.json`, public
 * places only) and the copies of the v0.1.10 and v0.1.13 fixtures of `androidApp/src/test/resources/areas/`. T444h: the
 * hand-written v0.1.54 store (`areas-v0.1.54.json` and `areas2-v0.1.54.json`): v0.1.53's records, which v0.1.54 writes in the
 * same form, and wave 54's three: Switzerland's roads row (T434), a "Main roads only" area at Rainier (T449) and an area in
 * parts with a raise (T417, T386). Read here (JVM) because commonTest has no resource loading.
 */
internal object WantFixtures {
    fun text(name: String): String = WantFixtures::class.java.getResourceAsStream("/areas/$name")!!.use { it.readBytes().decodeToString() }

    /** Each release's two files (`areas2.json` null where that release wrote none). */
    val releases: List<Triple<String, String, String?>> = listOf(
        Triple("v0.1.55", "areas-v0.1.55.json", "areas2-v0.1.55.json"), // T444c: written by a v0.1.55 debug build on an emulator
        Triple("v0.1.54", "areas-v0.1.54.json", "areas2-v0.1.54.json"),
        Triple("v0.1.53", "areas-v0.1.53.json", "areas2-v0.1.53.json"),
        Triple("v0.1.13", "areas-v0.1.13.json", "areas2-v0.1.13.json"),
        Triple("v0.1.10", "areas-v0.1.10.json", null),
    )

    fun files(release: String): Pair<String, String?> = releases.first { it.first == release }.let { text(it.second) to it.third?.let { s -> text(s) } }

    fun records(release: String): List<AreaRecord> = files(release).let { (m, s) -> AreaRecordFiles.decode(m, s).records }

    /** The two releases whose phones hold pack files and stubs: the last two. */
    val recent = setOf("v0.1.54", "v0.1.53")

    /** The pack files on the v0.1.53 and v0.1.54 phone: `rainier-z13` and `mont-blanc` with records, three without (two of equal bounds). */
    val packFiles = listOf(
        PackFile("rainier-z13", PackBounds(-121.86, 46.78, -121.66, 46.93), WantDepths(13, 0, 13)),
        PackFile("mont-blanc", PackBounds(6.78, 45.8, 6.95, 45.93), WantDepths(14, 0, 14)),
        PackFile("glacier-waterton", PackBounds(-114.05, 48.92, -113.8, 49.08), WantDepths(13, 0, 14), createdAt = 1_761_000_000_000L),
        PackFile("matterhorn", PackBounds(7.62, 45.95, 7.7, 46.0), WantDepths(13, 0, 14)),
        PackFile("matterhorn-2026", PackBounds(7.62, 45.95, 7.7, 46.0), WantDepths(13, 0, 14)),
    )

    /**
     * The records whose stored id is not the content id of their stored shape: the three peak reads whose disc passes 20 km,
     * written by `AreaOfInterest.around` as a 48-vertex ring. Their id was computed from the ring in memory; the record keeps the
     * ring rounded to 7 decimals and the id rounds each coordinate to 6, so a coordinate whose seventh decimal moves the sixth
     * changes the id. That is why the want stores its content id (spec §2 as corrected by T444); they keep their id like every
     * other record (`WantIdTest`).
     */
    val idNotReproduced = setOf(
        "Seen from the Horizon view, 30 km around Liberty Cap", "Seen from the Panorama, 100 km around Gibraltar Rock", "Peak names, 30 km around Camp Muir",
    )

    /** Wave 54's records of the v0.1.54 fixture, by name. */
    const val ROADS_ROW = "Switzerland"
    const val ROADS_AREA = "Rainier main roads"
    const val PARTS_RAISE = "Rainier and the Tatoosh"

    fun migrate(release: String, seed: Int = 53, packs: List<PackFile> = if (release in recent) packFiles else emptyList(), storedOff: Set<String> = if (release in recent) setOf("glacier-waterton") else emptySet()): WantMigration.Result =
        files(release).let { (m, s) -> WantMigration.import(null, m, s, Random(seed), packs, storedOff) }
}

/**
 * T444 (the want's specification §3 and §5): the import of every fixture: each record's want and its asks (a trip's corridor
 * a trip ask, each kept peak read a view ask of its title, otherwise the user), `keep` from `pinned`, `holding` from
 * `raise`, the state carried in `progress`, the opaque record kept, the entry with no id unreadable, and the fold's counts
 * (a pack with one record, with two, with none; a record with no file; two record-less packs with equal bounds).
 */
class WantMigrationTest {
    private fun byName(r: WantMigration.Result, name: String): Want = r.store.wants.single { it.name == name && it.pack == null }

    @Test
    fun theV0153StoreImportsEveryKind() {
        val r = WantFixtures.migrate("v0.1.53")
        val c = r.counters
        assertEquals(18, c.recordsRead) // 8 in areas.json, 10 in areas2.json besides the entry with no id
        assertEquals(14, c.wantsMade) // 13 readable records not naming a pack, and the opaque one
        assertEquals(1, c.opaqueRecords)
        assertEquals(1, c.unreadable)
        assertEquals(0, c.idMismatches) // every want carries its record's id
        assertEquals(WantFixtures.idNotReproduced.size, c.idsNotRecomputable) // kept although the stored shape gives another
        assertEquals(20, r.store.wants.size)
        assertEquals(1L, r.store.saveCount)
        assertEquals("An entry without an id", r.store.unreadable.single()["name"])
        // The asks.
        assertEquals(listOf(Ask.trip("t5k1l1ne")), byName(r, "Skyline Trail loop").asks)
        val views = r.store.wants.filter { it.viewOnly }.associate { it.name.substringBefore(',') to it.asks.single().view }
        assertEquals(
            mapOf("Seen from the Horizon view" to Ask.VIEW_HORIZON, "What can I see from here" to Ask.VIEW_VIEWSHED, "Seen from the Panorama" to Ask.VIEW_PANORAMA, "Peak names" to null),
            views,
        )
        assertTrue(r.store.wants.filter { it.viewOnly }.all { it.heading == WantHeading.BY_THE_APP && it.depths?.elevationMax == null && !it.flags.routing })
        assertEquals(listOf(Ask.USER), byName(r, "Grand Canyon rim").asks)
        assertEquals(listOf(Ask.USER), byName(r, "Everest overview").asks) // demMaxZoom 0 at zoom 7 is not the peak form
        assertEquals(WantDepths(0, 5, 7), byName(r, "Everest overview").depths)
        // The flags and the state.
        assertEquals(false, byName(r, "Around Paradise").flags.keep)
        assertEquals("cancelled", byName(r, "Around Paradise").progress["state"])
        assertEquals(true, byName(r, "Around Paradise").progress["cancelled"])
        val parts = byName(r, "Around Panorama Point")
        assertTrue(parts.flags.contours)
        assertEquals(mapOf("count" to 3L, "saved" to 1L, "started" to true, "updating" to false), parts.progress["parts"])
        assertEquals(12L, (parts.progress["cursor"] as Map<*, *>)["z"])
        assertNotNull(parts.progress["autoResume"])
        val raise = byName(r, "Paradise meadows")
        assertEquals(Holding(raise.shape!!, ZoomTriple(8, 14, 13), deferred = false), raise.holding)
        assertEquals(ZoomTriple(8, 15), raise.zooms)
        // The opaque record: kept whole, pinned by its box.
        val opaque = r.store.wants.single { it.record != null }
        assertEquals("c1f0e2d3c4b5a6978", opaque.contentId)
        assertEquals(PackBounds(-124.8, 45.5, -116.9, 49.0), opaque.bounds)
        assertEquals(13, opaque.maxZoom)
        // Each record's id is a want's content id.
        val records = WantFixtures.records("v0.1.53").filter { it.pack == null || it.opaque != null }
        for (rec in records) assertTrue(r.store.wants.any { it.contentId == rec.id }, rec.name)
    }

    @Test
    fun theFoldGivesOneWantPerPackName() {
        val r = WantFixtures.migrate("v0.1.53")
        val c = r.counters
        assertEquals(6, c.packWants)
        assertEquals(4, c.packRecordsFolded) // rainier-z13 one, mont-blanc two, bonneville one
        assertEquals(3, c.packsWithoutRecord) // glacier-waterton, matterhorn, matterhorn-2026
        assertEquals(1, c.packRecordsWithoutFile) // bonneville
        val packs = r.store.wants.filter { it.pack != null }.associateBy { it.pack!! }
        assertEquals(setOf("rainier-z13", "mont-blanc", "bonneville", "glacier-waterton", "matterhorn", "matterhorn-2026"), packs.keys)
        // A pack with one record: that record's shape and triple, under its content id.
        val rainier = packs.getValue("rainier-z13")
        assertEquals(ZoomTriple(8, 13), rainier.zooms)
        assertEquals(WantFixtures.records("v0.1.53").single { it.pack == "rainier-z13" }.id, rainier.contentId)
        // With two: the newest gives the triple and the content id; off because one record was.
        val mb = packs.getValue("mont-blanc")
        val mbRecords = WantFixtures.records("v0.1.53").filter { it.pack == "mont-blanc" }.sortedByDescending { it.createdAt }
        assertEquals(ZoomTriple(8, 14), mb.zooms)
        assertEquals(mbRecords.first().id, mb.contentId)
        assertTrue(mb.flags.off)
        // A record whose file is gone stays a want with its pack.
        assertEquals("bonneville", packs.getValue("bonneville").pack)
        assertEquals(ZoomTriple(8, 13), packs.getValue("bonneville").zooms)
        // With none: the header's box and zooms, no area, no content id; off when PackSet lists it.
        val gw = packs.getValue("glacier-waterton")
        assertNull(gw.zooms)
        assertNull(gw.contentId)
        assertEquals(WantDepths(13, 0, 14), gw.depths)
        assertEquals(PackBounds(-114.05, 48.92, -113.8, 49.08), gw.bounds)
        assertTrue(gw.flags.off)
        assertEquals(1_761_000_000_000L, gw.createdAt)
        // Two record-less packs with equal bounds are two wants.
        assertEquals(packs.getValue("matterhorn").bounds, packs.getValue("matterhorn-2026").bounds)
        assertTrue(packs.getValue("matterhorn").id != packs.getValue("matterhorn-2026").id)
        // No pack's want asks a cell.
        val u = WantUnion("10.0.2.2_8765", demMinZoom = 6)
        assertTrue(packs.values.all { u.cellsOf(it).isEmpty })
    }

    @Test
    fun theOlderFixturesImport() {
        val v10 = WantFixtures.migrate("v0.1.10")
        assertEquals(3, v10.counters.recordsRead)
        assertEquals(1, v10.counters.packRecordsWithoutFile) // rainier-z13, its file not given
        assertEquals(listOf(Ask.trip("r1a2b3c4")), byName(v10, "Skyline part").asks)
        assertEquals(false, byName(v10, "Around Paradise").flags.keep)
        assertEquals("3 tiles could not be fetched; download again to finish", byName(v10, "Around Paradise").progress["error"])
        val v13 = WantFixtures.migrate("v0.1.13")
        assertEquals(5, v13.counters.recordsRead)
        assertEquals(0, v13.counters.idMismatches)
        assertEquals(ZoomTriple(8, 13), byName(v13, "Rainier region").zooms)
        assertEquals(AreaShape.KIND_POLYGON, byName(v13, "Rainier region").shape!!.kind)
        assertEquals(mapOf("sources" to mapOf("dem" to "", "osm" to "20261015")), byName(v13, "Drawn area Oct 20, 2026").versions)
    }

    @Test
    fun aRecordKeyNothingMapsIsCarriedInProgress() {
        val rec = linkedMapOf<String, Any?>(
            "id" to "a053d4ae39a34d80c", "name" to "Grand Canyon rim", "pinned" to true, "state" to "done", "createdAt" to 1L,
            "area" to linkedMapOf("kind" to "box", "bbox" to listOf(-112.2, 36.03, -112.03, 36.15), "minZoom" to 8L, "maxZoom" to 14L, "name" to "Grand Canyon rim"),
            "note" to "kept for the rim walk", "roadsRow" to linkedMapOf("country" to "US"),
        )
        val r = WantMigration.import(null, MiniJson.encode(linkedMapOf("version" to 1, "areas" to listOf(rec))), null, Random(1))
        val w = r.store.wants.single()
        assertEquals("kept for the rim walk", w.progress["note"])
        assertEquals(mapOf("country" to "US"), w.progress["roadsRow"])
        assertEquals(mapOf("note" to "kept for the rim walk", "roadsRow" to mapOf("country" to "US")), WantView.toRecord(WantStore.decode(r.store.encode()).wants.single())!!.extra)
    }

    @Test
    fun theImportRunAgainOverItsOwnOutputChangesNothing() {
        for (release in WantFixtures.recent) {
            val first = WantFixtures.migrate(release)
            val second = WantMigration.import(first.store.encode(), first.mainText, first.siblingText, Random(2), WantFixtures.packFiles, setOf("glacier-waterton"))
            assertEquals(0, second.counters.recordsRead, release)
            assertEquals(0, second.counters.stubsAdopted + second.counters.stubsDropped + second.counters.stubsRemoved + second.counters.packWants, release)
            // Every want writes a stub but the packs' own and (T444h) a want asked only by roads rows.
            assertEquals(first.store.wants.count { it.pack == null && !it.roadsAskedOnly }, second.counters.stubsRead, release)
            assertEquals(first.store.wants.map { MiniJson.encode(it.json()) }, second.store.wants.map { MiniJson.encode(it.json()) }, release)
            assertEquals(2L, second.store.saveCount, release)
        }
    }

    /**
     * T444h: the v0.1.54 store. v0.1.53's kinds import as before; Switzerland's roads row reads a `roads` ask (under "Downloaded by
     * the app", where the app lists it) and stays a row in the record view; the "Main roads only" area at Rainier is the user's,
     * with no elevation depth; both ask their manifest's tiles (margin 0, z7 alone); the area in parts holds its raise and carries
     * its `parts` (with `passVersions`) in `progress`.
     */
    @Test
    fun theV0154StoreImportsWave54sRows() {
        val r = WantFixtures.migrate("v0.1.54")
        val c = r.counters
        assertEquals(21, c.recordsRead) // v0.1.53's 18 and wave 54's three
        assertEquals(17, c.wantsMade)
        assertEquals(1, c.opaqueRecords)
        assertEquals(1, c.unreadable)
        assertEquals(0, c.idMismatches)
        assertEquals(23, r.store.wants.size)
        assertEquals(6, c.packWants)
        // The roads row.
        val row = byName(r, WantFixtures.ROADS_ROW)
        assertEquals(listOf(Ask.roads()), row.asks)
        assertEquals(WantHeading.BY_THE_APP, row.heading)
        assertTrue(row.roadsOnly && row.roadsAskedOnly)
        assertEquals(WantDepths(null, 7, 7), row.depths)
        val rowRecord = WantFixtures.records("v0.1.54").single { it.name == WantFixtures.ROADS_ROW }
        assertEquals("CHE", WantView.roadsCountryOf(rowRecord)?.code)
        assertEquals(rowRecord.id, row.contentId)
        val shown = WantView.toRecord(row)!!
        assertEquals("CHE", RoadsRow.countryOf(shown.id, shown.area, shown.name)?.code) // the app's rule still lists it as the row
        // The "Main roads only" area: the user's, no elevation.
        val roadsArea = byName(r, WantFixtures.ROADS_AREA)
        assertEquals(listOf(Ask.USER), roadsArea.asks)
        assertEquals(WantHeading.YOUR_AREAS, roadsArea.heading)
        assertTrue(roadsArea.roadsOnly && !roadsArea.roadsAskedOnly)
        assertNull(roadsArea.depths!!.elevationMax)
        assertNull(WantView.roadsCountryOf(WantFixtures.records("v0.1.54").single { it.name == WantFixtures.ROADS_AREA }))
        // Each asks its manifest's z7 tiles, margin 0, with no elevation, and keeps them beside every pack.
        val u = WantUnion("10.0.2.2_8765", demMinZoom = 6)
        for (w in listOf(row, roadsArea)) {
            val cells = u.cellsOf(w)
            assertEquals(RoadsLayer.estimate(w.area!!).first.toLong(), cells.tileCount, w.name)
            assertEquals(listOf("10.0.2.2_8765" to AreaManifest.ROUTE_OSM), cells.routes, w.name)
            assertEquals(cells, WantUnion.intersect(u.wanted(r.store.wants), cells), w.name)
        }
        assertEquals(4L, u.cellsOf(row).tileCount)
        // The area in parts with a raise.
        val parts = byName(r, WantFixtures.PARTS_RAISE)
        assertEquals(ZoomTriple(8, 15), parts.zooms)
        assertEquals(Holding(parts.shape!!, ZoomTriple(8, 14, 13), deferred = false), parts.holding)
        val versions = mapOf("sources" to mapOf("dem" to "z15d15", "osm" to "20261128"))
        assertEquals(mapOf("count" to 3L, "saved" to 1L, "started" to true, "updating" to false, "passVersions" to versions), parts.progress["parts"])
        assertEquals(versions, parts.versions)
        assertEquals("direct://sources", parts.progress["source"])
        // v0.1.53's kinds as before.
        assertEquals(listOf(Ask.trip("t5k1l1ne")), byName(r, "Skyline Trail loop").asks)
        assertEquals(4, r.store.wants.count { it.viewOnly })
        for (rec in WantFixtures.records("v0.1.54").filter { it.pack == null || it.opaque != null }) assertTrue(r.store.wants.any { it.contentId == rec.id }, rec.name)
    }
}
