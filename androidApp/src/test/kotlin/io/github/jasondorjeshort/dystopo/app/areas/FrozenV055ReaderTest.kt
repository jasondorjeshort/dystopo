package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.blocks.MoveCounts
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantMigration
import io.github.jasondorjeshort.dystopo.areas.WantStubs
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T444c (the want's specification §3, "on the old reader itself"): the stubs this build writes, read by a frozen copy of v0.1.55's
 * reader ([V055]), over the stores of v0.1.54 and v0.1.55: every stub is a record kept opaque under its content id, pinned by its box
 * at its versions so the old `dropUnheld` keeps every tile of the want's cover when its source has moved on (and drops them without
 * `versions`), never resumed (`unfinished`), with no cursor and the fetch log's name of its id; a roads row writes none; an off map is
 * off for the old build through the list beside the primary; the old build's own save (the stubs written back, one row removed, a new
 * record) imports back with that row's want removed, the new record's want made and nothing else changed.
 */
class FrozenV055ReaderTest {
    private fun migrate(release: String, seed: Int = 1): WantMigration.Result =
        WantMigration.import(null, WantsFixtures.main(release), WantsFixtures.sibling(release), Random(seed), WantsFixtures.packs(release), WantsFixtures.storedOff(release))

    /** The heap the old build's opaque pin box is cut to: a 576 MB emulator's (`AreaDownload.heapTiles`). */
    private val heapTiles = AreaLimit.maxTiles(576L * 1024 * 1024)

    @Test
    fun theOldReaderKeepsEveryStubOpaqueUnderItsContentIdAndNeverResumesIt() {
        for (release in WantsFixtures.releases) {
            val m = migrate(release)
            val old = V055.AreaFiles.decode(m.mainText, m.siblingText)
            val stubbed = m.store.wants.filter { WantStubs.stubbed(it) }
            assertTrue(stubbed.isNotEmpty(), release)
            assertTrue(old.unreadable.isEmpty(), release)
            assertEquals(stubbed.map { it.contentId }, old.records.map { it.id }, release)
            for ((w, r) in stubbed.zip(old.records)) {
                val what = "${w.name} ($release)"
                assertNotNull(r.opaque, what)
                assertEquals("area record without area", r.opaque!!.reason, what)
                assertEquals(w.name, r.name, what)
                assertEquals(w.flags.keep, r.pinned, what)
                if (w.record == null) assertEquals(w.versions, r.versions, what) // an opaque want keeps its record whole, versions in it
                assertEquals(w.bounds.toList(), r.area.bounds.toList(), what)
                assertEquals(w.maxZoom, r.area.maxZoom, what)
                assertFalse(V055.unfinished(r), "$what: the old resume never takes it")
                assertNull(r.cursor, "$what: no cursor, so no count carried (vectorBytes, largestTile)")
                assertNull(r.autoResume, what)
                assertNull(r.pack, what)
                // Its fetch log and manifest are its content id's, the files the old build deletes at its Remove.
                assertEquals("${w.contentId}.fetched.json", V055.fetchedFile(File("."), r.id).name, what)
            }
            // A roads row writes no stub: the old build lists no such row.
            val roads = m.store.wants.filter { it.roadsAskedOnly }
            for (w in roads) assertTrue(old.records.none { it.id == w.contentId }, "${w.name} ($release)")
            // Written back by the old build's own save, each stub is byte for byte what it read.
            val back = V055.AreaFiles(old.records)
            assertEquals(MiniJson.parseObject(m.siblingText)["areas"], MiniJson.parseObject(back.siblingText()!!)["areas"], release)
            assertEquals(WantStubs.mainText(), back.mainText(), release)
        }
    }

    @Test
    fun theOldPinsHoldEveryTileOfEachWantsCoverAtItsVersionsAndDropThemWithout() {
        for (release in WantsFixtures.releases) {
            val m = migrate(release)
            val stubs = (MiniJson.parseObject(m.siblingText)["areas"] as List<*>).map { @Suppress("UNCHECKED_CAST") (it as Map<String, Any?>) }
            val pins = V055.pins(V055.AreaFiles.decode(m.mainText, m.siblingText).records, heapTiles)
            val bare = V055.pins(stubs.map { V055.Record.parse(it - "versions") }, heapTiles)
            var checked = 0
            var dropped = 0
            for (w in m.store.wants.filter { WantStubs.stubbed(it) && it.record == null && it.flags.keep }) for ((source, names) in w.versions) {
                val cover = WantUnion(source, demMinZoom = 6).coverOf(w)
                for (route in listOf(AreaManifest.ROUTE_DEM, AreaManifest.ROUTE_OSM)) {
                    val v = names[route]?.takeIf { it.isNotEmpty() } ?: continue
                    val current = mapOf(AreaManifest.ROUTE_DEM to "moved-dem", AreaManifest.ROUTE_OSM to "moved-osm") // the source moved past v
                    val ext = if (route == AreaManifest.ROUTE_DEM) "png" else "pbf"
                    for (z in cover.zooms(source, route)) for ((x, y) in cover.tiles(source, route, z).tiles()) {
                        val key = "$source/$route@$v/$z/$x/$y.$ext"
                        assertFalse(V055.dropUnheld(key, source, current, pins), "${w.name} ($release): $key")
                        if (V055.dropUnheld(key, source, current, bare)) dropped++
                        checked++
                    }
                }
            }
            assertTrue(checked > 0, "$release: tiles at a version")
            assertTrue(dropped > 0, "$release: without `versions` the old build drops them ($dropped of $checked)")
        }
    }

    @Test
    fun anOffMapStaysOffForTheOldBuildThroughTheListBesideThePrimary() {
        for (release in WantsFixtures.releases) {
            val m = migrate(release)
            val off = io.github.jasondorjeshort.dystopo.app.areas.WantBook.offPacksOf(m.store)
            assertTrue(off.isNotEmpty(), release)
            // The old reader finds no record naming a map under the stubs, so the list is what keeps them off ([Areas] writes it at the import).
            assertEquals(emptySet(), V055.offPacksIn(m.mainText, m.siblingText), release)
            val root = Files.createTempDirectory("off").toFile().apply { deleteOnExit() }
            for (name in off) PackSet.storeOff(listOf(root), name, true)
            assertEquals(off, PackSet.storedOff(listOf(root)), release)
        }
    }

    @Test
    fun theOldBuildsSaveImportsBackWithItsRemoveAndItsNewRecordAndNothingElse() {
        for (release in WantsFixtures.releases) {
            val m = migrate(release)
            val old = V055.AreaFiles.decode(m.mainText, m.siblingText).records
            val removed = old.first()
            // A new record the old build made (a box at Paradise), written as it writes records.
            val made = V055.Record.parse(MiniJson.parseObject("""{"id":"a00000000000000aa","name":"Made in the old build","kind":"box","content":"tiles","pinned":true,"state":"done","bounds":[-121.75,46.77,-121.72,46.8],"zooms":[8,14],"area":{"kind":"box","bounds":[-121.75,46.77,-121.72,46.8],"minZoom":8,"maxZoom":14},"versions":{},"createdAt":1765000000000}"""))
            val files = V055.AreaFiles(old.drop(1) + made)
            val back = WantMigration.import(m.store.encode(), files.mainText(), files.siblingText(), Random(2), WantsFixtures.packs(release), WantsFixtures.storedOff(release))
            assertEquals(1, back.counters.stubsRemoved, release)
            assertEquals(0, back.counters.stubsAdopted + back.counters.stubsDropped, release)
            assertEquals(1, back.counters.wantsMade, release)
            assertTrue(back.store.wants.none { it.contentId == removed.id && it.pack == null }, release)
            val mine = back.store.wants.single { it.name == "Made in the old build" }
            assertEquals("a00000000000000aa", mine.contentId)
            // Every other want as it was, its local id included; the roads row kept though it wrote no stub.
            val before = m.store.wants.filter { it.contentId != removed.id || it.pack != null }.map { it.id }
            assertEquals(before, back.store.wants.filter { it !== mine }.map { it.id }, release)
            for (w in m.store.wants.filter { it.roadsAskedOnly }) assertNotNull(back.store.wants.singleOrNull { it.id == w.id }, release)
        }
    }

    @Test
    fun aStubKeepsTheKeysTheOldOpaqueOfReadsAndNoArea() {
        for (release in WantsFixtures.releases) {
            val stubs = (MiniJson.parseObject(migrate(release).siblingText)["areas"] as List<*>).map { it as Map<*, *> }
            for (s in stubs) {
                assertTrue("area" !in s, "${s["name"]}")
                for (k in WantStubs.KEYS) assertTrue(k in s, "${s["name"]} lacks $k")
                assertTrue(Want.boundsOf(s["bounds"]) != null)
            }
        }
    }

    /** T572b: an app before the blocks reads an area whose tiles moved as the finished one it is; only its own save drops what it does not know. */
    @Test
    fun aMovedAreaReads() {
        val area = AreaOfInterest(AreaShape.Box(-121.75, 46.77, -121.72, 46.8), 8, 14, "Paradise")
        val r = Areas.Record(area.id, "Paradise", area, 5, state = "done", source = "s", versions = mapOf("s" to mapOf("osm" to "v1")))
        val moved = r.copy(moved = true, blocksOnly = true).let { MoveCounts.sized(it, it, MoveCounts.Size(9, 0)) { true }!! } // T617: counted too
        val old = V055.Record.parse(MiniJson.parseObject(MiniJson.encode(moved.json())))
        assertNull(old.opaque)
        assertEquals(V055.Record.parse(MiniJson.parseObject(MiniJson.encode(r.copy(bytes = 9).json()))).json(), old.json())
        assertFalse(V055.unfinished(old), "it fetches nothing by itself for it")
        val back = Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(old.json())))
        assertEquals(r.copy(bytes = 9).json(), back.json(), "as before the move: its loose tiles are looked for again")
    }

    // T443c
    /**
     * T443c (spec §3: "a want holding two versions of one name writes one stub per version map"): a want mid-refresh, its vector tiles
     * at two versions cell by cell (an Update cut short at half), writes two stubs, the second `<content id>.2` with `stubOf`; the old
     * reader keeps both opaque, and its `dropUnheld` keeps every tile of the cover at either version once the source has moved past
     * both (without the `.2` stub it drops the newer ones); the import reads them back into the one want, adopting and removing nothing.
     */
    @Test
    fun aWantMidRefreshWritesTwoStubsAndTheOldReaderKeepsBothVersions() {
        for (release in WantsFixtures.releases) {
            val m = migrate(release)
            val w0 = m.store.wants.first { WantStubs.stubbed(it) && it.record == null && it.flags.keep && it.versions.values.any { n -> !n["osm"].isNullOrEmpty() } }
            val source = w0.versions.entries.first { !it.value["osm"].isNullOrEmpty() }.key
            val oldV = w0.versions.getValue(source).getValue("osm")
            val newV = "$oldV-refreshed"
            val summary = io.github.jasondorjeshort.dystopo.areas.CellVersionSummary(mapOf(source to mapOf("osm" to listOf(
                io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.Held(oldV, 20), io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.Held(newV, 20),
            ))))
            val w = w0.copy(progress = w0.progress + (io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY to summary.json()))
            val store = m.store.copy(wants = m.store.wants.map { if (it.id == w.id) w else it })
            val sibling = WantStubs.siblingText(store) { WantBook.stubMaps(it) }
            val old = V055.AreaFiles.decode(WantStubs.mainText(), sibling)
            val mine = old.records.filter { it.id == w.contentId || it.id == "${w.contentId}.2" }
            assertEquals(listOf(w.contentId, "${w.contentId}.2"), mine.map { it.id }, release)
            assertTrue(mine.all { it.opaque != null && !V055.unfinished(it) }, release)
            assertEquals(oldV, mine[0].versions[source]?.get("osm"), release)
            assertEquals(newV, mine[1].versions[source]?.get("osm"), release)
            assertEquals(w.contentId, mine[1].opaque!!.raw[WantStubs.STUB_OF], release)
            assertEquals(w0.versions.getValue(source) - "osm", mine[1].versions.getValue(source) - "osm", "$release: the other names as the want holds them")
            // The old build's dropUnheld with the source moved past both versions: every tile of the cover kept at each.
            val pins = V055.pins(old.records, heapTiles)
            val withoutTwo = V055.pins(old.records.filter { it.id != "${w.contentId}.2" }, heapTiles)
            val cover = WantUnion(source, demMinZoom = 6).coverOf(w)
            val current = mapOf("dem" to "moved-dem", "osm" to "moved-osm")
            var checked = 0
            var droppedWithoutTwo = 0
            for (z in cover.zooms(source, "osm")) for ((x, y) in cover.tiles(source, "osm", z).tiles()) {
                for (v in listOf(oldV, newV)) {
                    assertFalse(V055.dropUnheld("$source/osm@$v/$z/$x/$y.pbf", source, current, pins), "$release: osm@$v $z/$x/$y")
                    checked++
                }
                if (V055.dropUnheld("$source/osm@$newV/$z/$x/$y.pbf", source, current, withoutTwo)) droppedWithoutTwo++
            }
            assertTrue(checked > 0, release)
            assertTrue(droppedWithoutTwo > 0, "$release: the newer version needs its own stub")
            // Read back: the two stubs are the one want's; nothing adopted, dropped or removed; a want of one version writes one stub.
            val back = WantMigration.import(store.encode(), WantStubs.mainText(), sibling, Random(3), WantsFixtures.packs(release), WantsFixtures.storedOff(release))
            assertEquals(0, back.counters.stubsAdopted + back.counters.stubsDropped + back.counters.stubsRemoved, release)
            assertEquals(store.wants.map { it.id }, back.store.wants.map { it.id }, release)
            assertEquals(summary, io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.parse(back.store.wants.single { it.id == w.id }.progress[io.github.jasondorjeshort.dystopo.areas.CellVersionSummary.KEY]), "$release: the summary kept")
            assertEquals(listOf(w0.versions), WantBook.stubMaps(w0), release)
            // T573a: the loop renewed the area since; nothing takes the older app's summary away, and it says nothing any more.
            val renewed = w.copy(progress = w.progress + ("versions" to w.versions + (source to w.versions.getValue(source) + ("osm" to newV))))
            assertEquals(listOf(renewed.versions), WantBook.stubMaps(renewed), release)
            // The old build's Remove of the newer row alone leaves the want (its first stub still there; the save count read back).
            val files = V055.AreaFiles(old.records.filter { it.id != "${w.contentId}.2" })
            val removedTwo = WantMigration.import(store.encode(), files.mainText(), files.siblingText(), Random(4), WantsFixtures.packs(release), WantsFixtures.storedOff(release))
            assertNotNull(removedTwo.store.wants.singleOrNull { it.id == w.id }, release)
        }
    }
    // end T443c
}
