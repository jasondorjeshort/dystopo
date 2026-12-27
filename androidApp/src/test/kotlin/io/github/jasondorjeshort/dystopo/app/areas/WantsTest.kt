package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaRecordFiles
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.PackFile
import io.github.jasondorjeshort.dystopo.areas.WantDepths
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.areas.WantStubs
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T444c's fixtures, read from `shared/src/commonTest/resources/areas/` (the module's directory is the tests' working one). */
internal object WantsFixtures {
    private fun dir(): File = listOf(File("../shared/src/commonTest/resources/areas"), File("shared/src/commonTest/resources/areas")).first { it.isDirectory }

    fun text(name: String): String = File(dir(), name).readText()

    /** The last two releases' stores: v0.1.54's hand-written one (T444h) and v0.1.55's, written by a v0.1.55 debug build. */
    val releases = listOf("v0.1.54", "v0.1.55")

    fun main(release: String): String = text("areas-$release.json")
    fun sibling(release: String): String = text("areas2-$release.json")

    /** The pack files of each phone: v0.1.54's (the shared tests' list), v0.1.55's (the emulator's at the time its store was read). */
    fun packs(release: String): List<PackFile> = when (release) {
        "v0.1.54" -> listOf(
            PackFile("rainier-z13", PackBounds(-121.86, 46.78, -121.66, 46.93), WantDepths(13, 0, 13)),
            PackFile("mont-blanc", PackBounds(6.78, 45.8, 6.95, 45.93), WantDepths(14, 0, 14)),
            PackFile("glacier-waterton", PackBounds(-114.05, 48.92, -113.8, 49.08), WantDepths(13, 0, 14), createdAt = 1_761_000_000_000L),
            PackFile("matterhorn", PackBounds(7.62, 45.95, 7.7, 46.0), WantDepths(13, 0, 14)),
        )
        else -> V055_PACKS
    }

    fun storedOff(release: String): Set<String> = if (release == "v0.1.54") setOf("glacier-waterton") else V055_OFF

    /**
     * The v0.1.55 emulator's pack files when its store was read: the Rainier pack pushed as the primary (`default`, no record) and
     * the catalog's `rainier-fine` (no record either; turned off). Its store: a drawn area at Rainier fetched from a local server
     * ("Rainier summit"), an area kept as tiles at Paradise (T377's fixture), the roads row of the USA (T434's fixture) and an area in
     * nine parts stopped at the cap (T464's fixture).
     */
    val V055_PACKS = listOf(
        PackFile("default", PackBounds(-121.95, 46.68, -121.45, 46.98), WantDepths(14, 6, 14)),
        PackFile("rainier-fine", PackBounds(-121.82, 46.8, -121.68, 46.9), WantDepths(14, 8, 14), createdAt = 1_796_795_600_000L),
    )
    val V055_OFF = setOf("rainier-fine")
}

/**
 * T444c (the want's specification §3, pass 2): the store on the phone over the last two releases' stores. A clock is injected: a crash
 * between each pair of writes at the first import and at a later save, the reconcile at start (the import every start, the pack files'
 * own wants), the copies' end after 30 days, an unreadable store giving `storeLost` with every stub adopted; and the two-way view
 * ([WantBook]): `GET /areas`' records unchanged, a write through `Areas.update` keeping the want's local id and asks, a re-key an
 * edit of the same want, a Remove taking its want, a pack found by its file kept.
 */
class WantsTest {
    private class Crash(step: String) : RuntimeException("crash before $step")

    private val t0 = 1_765_000_000_000L
    private var now = t0
    private val day = 24L * 3600 * 1000

    private fun tmp(): File = Files.createTempDirectory("wants").toFile().apply { deleteOnExit() }

    private fun files(dir: File, crashAt: String? = null) = WantFiles(dir, { now }) { s -> if (s == crashAt) throw Crash(s) }

    private fun seed(release: String): File = tmp().also { d ->
        File(d, WantFiles.MAIN).writeText(WantsFixtures.main(release))
        File(d, WantFiles.SIBLING).writeText(WantsFixtures.sibling(release))
    }

    private fun load(dir: File, release: String, crashAt: String? = null, seed: Int = 1): WantFiles.Loaded =
        files(dir, crashAt).load(WantsFixtures.packs(release), WantsFixtures.storedOff(release), Random(seed))

    /** The store a clean first import gives, as `(content id or pack, name)`. */
    private fun shape(s: WantStore) = s.wants.map { (it.contentId ?: "pack:${it.pack}") to it.name }.sortedBy { it.first + it.second }

    @Test
    fun theFirstStartImportsCopiesTheOriginalsAsideAndWritesTheStoreThenTheStubs() {
        for (release in WantsFixtures.releases) {
            val dir = seed(release)
            val l = load(dir, release)
            assertTrue(l.first, release)
            val s = WantStore.decode(File(dir, WantStore.FILE).readText())
            assertEquals(l.store.wants.map { it.id }, s.wants.map { it.id }, release)
            // The originals copied aside, byte for byte, at the import's time.
            assertEquals(WantsFixtures.main(release), File(dir, "areas.json.pre-wants").readText())
            assertEquals(WantsFixtures.sibling(release), File(dir, "areas2.json.pre-wants").readText())
            assertEquals(listOf("areas.json.pre-wants", "areas2.json.pre-wants"), l.copied)
            // The old names hold the stubs, with the store's save count.
            assertEquals(WantStubs.mainText(), File(dir, WantFiles.MAIN).readText())
            val sibling = MiniJson.parseObject(File(dir, WantFiles.SIBLING).readText())
            assertEquals(s.saveCount, sibling[WantStubs.SAVE_COUNT], release)
            assertEquals(s.wants.sumOf { WantStubs.of(it).size }, (sibling["areas"] as List<*>).size, release)
            // One want per record not naming a pack (the opaque one too) and per pack name, records or file.
            val records = AreaRecordFiles.decode(WantsFixtures.main(release), WantsFixtures.sibling(release)).records
            val packNames = (records.mapNotNull { it.pack } + WantsFixtures.packs(release).map { it.name }).toSet()
            assertEquals(records.count { it.pack == null || it.opaque != null } + packNames.size, s.wants.size, release)
            for (r in records.filter { it.pack == null }) assertNotNull(s.wants.singleOrNull { it.contentId == r.id && it.pack == null }, "${r.name} ($release)")
            for (p in packNames) assertNotNull(s.wants.singleOrNull { it.pack == p }, "$p ($release)")
            // No temporary file left.
            assertTrue(dir.listFiles()!!.none { it.name.endsWith(WantFiles.TMP_SUFFIX) }, release)
        }
    }

    @Test
    fun theRecordsShownAreTheOldBuildsRecordsWithTheirKeysUnchanged() {
        for (release in WantsFixtures.releases) {
            val l = load(seed(release), release)
            val shown = WantBook().adopt(l.store).associateBy { it.id }
            val old = AreaFiles.decode(WantsFixtures.main(release), WantsFixtures.sibling(release)).records
            for (r in old) {
                val s = shown[r.id]
                if (r.pack != null && r.opaque == null && old.any { o -> o.pack == r.pack && o.createdAt > r.createdAt }) continue // the older of a pack's records folds
                assertNotNull(s, "${r.name} ($release)")
                assertEquals(listOf(r.id, r.state, r.tiles, r.bytes, r.pinned, r.name), listOf(s.id, s.state, s.tiles, s.bytes, s.pinned, s.name), "${r.name} ($release)")
                assertEquals(r.copy(off = s.off), s, "${r.name} ($release): every field") // a pack's record reads off when its map is
            }
        }
    }

    @Test
    fun aCrashBetweenAnyTwoWritesOfTheFirstImportLeavesWhatTheNextStartReadsRight() {
        for (release in WantsFixtures.releases) {
            val clean = load(seed(release), release).store
            for (step in WantFiles.STEPS) {
                val dir = seed(release)
                assertFailsWith<Crash> { load(dir, release, crashAt = step) }
                val again = load(dir, release, seed = 2)
                assertEquals(shape(clean), shape(again.store), "$release, crash before $step")
                assertFalse(again.counters.storeLost, "$release, $step")
                assertEquals(0, again.counters.stubsAdopted + again.counters.stubsRemoved, "$release, $step")
                // The copies are the originals whatever the crash, never the stubs.
                assertEquals(WantsFixtures.main(release), File(dir, "areas.json.pre-wants").readText(), "$release, $step")
                assertEquals(WantsFixtures.sibling(release), File(dir, "areas2.json.pre-wants").readText(), "$release, $step")
                // And a third start changes nothing.
                val third = load(dir, release, seed = 3)
                assertEquals(again.store.wants.map { it.id }, third.store.wants.map { it.id }, "$release, $step")
            }
        }
    }

    @Test
    fun aCrashBetweenTheWritesOfALaterSaveNeitherBringsARemovedAreaBackNorLosesANewOne() {
        for (release in WantsFixtures.releases) for (step in listOf(WantFiles.STEP_STUBS, WantFiles.STEP_MAIN)) {
            val dir = seed(release)
            val book = WantBook(Random(5))
            val records = LinkedHashMap(book.adopt(load(dir, release).store).associateBy { it.id })
            // A Remove, then the process dies before the stubs (or the empty areas.json) are written.
            val gone = records.values.first { it.pack == null && it.opaque == null }
            records.remove(gone.id)
            assertTrue(book.sync(records.values))
            assertFailsWith<Crash> { files(dir, crashAt = step).save(book.store) }
            val after = load(dir, release, seed = 6)
            assertTrue(after.store.wants.none { it.contentId == gone.id && it.pack == null }, "$release, $step: ${gone.name} came back")
            assertEquals(if (step == WantFiles.STEP_STUBS) 1 else 0, after.counters.stubsDropped, "$release, $step")
            // A new area, then the same crash: it stays, and that start writes its stub.
            val book2 = WantBook(Random(7))
            val recs2 = LinkedHashMap(book2.adopt(after.store).associateBy { it.id })
            val added = gone.copy(createdAt = t0 + 1)
            recs2[added.id] = added
            assertTrue(book2.sync(recs2.values))
            assertFailsWith<Crash> { files(dir, crashAt = step).save(book2.store) }
            val back = load(dir, release, seed = 8)
            val w = back.store.wants.single { it.contentId == added.id && it.pack == null }
            assertEquals(book2.store.wants.single { it.contentId == added.id }.id, w.id, "$release, $step: the same want")
            assertTrue(MiniJson.parseObject(File(dir, WantFiles.SIBLING).readText())["areas"].toString().contains(added.id), "$release, $step: its stub")
        }
    }

    @Test
    fun theCopiesGoAtTheFirstStartThirtyDaysAfterTheImport() {
        val dir = seed("v0.1.55")
        load(dir, "v0.1.55")
        now = t0 + 29 * day
        assertEquals(emptyList(), load(dir, "v0.1.55").copiesDeleted)
        assertEquals(2, files(dir).copiesJson().size)
        assertEquals(t0 + 30 * day, files(dir).copiesJson().first()["deleteAt"])
        now = t0 + 30 * day
        assertEquals(listOf("areas.json.pre-wants", "areas2.json.pre-wants"), load(dir, "v0.1.55").copiesDeleted)
        assertFalse(File(dir, "areas.json.pre-wants").exists() || File(dir, "areas2.json.pre-wants").exists())
        // Never copied again: the store exists, so no later start is a first import.
        now = t0 + 40 * day
        val later = load(dir, "v0.1.55")
        assertFalse(later.first)
        assertTrue(later.copied.isEmpty() && files(dir).copiesJson().isEmpty())
    }

    @Test
    fun anUnreadableStoreIsKeptAsBadAndEveryStubIsAdoptedWithTheLostRow() {
        for (release in WantsFixtures.releases) {
            val dir = seed(release)
            val first = load(dir, release)
            val stubs = first.store.wants.filter { WantStubs.stubbed(it) }
            val text = File(dir, WantStore.FILE).readText()
            File(dir, WantStore.FILE).writeText(text.substring(0, text.length / 2))
            val lost = load(dir, release)
            assertTrue(lost.counters.storeLost, release)
            assertEquals(stubs.sumOf { WantStubs.of(it).size }, lost.counters.stubsAdopted, release)
            assertEquals(text.substring(0, text.length / 2), File(dir, WantStore.FILE + WantFiles.BAD_SUFFIX).readText(), release)
            // Each adopted stub is a row kept opaque by its box and versions, its details lost; a roads row (no stub) is gone.
            val shown = WantBook().adopt(lost.store)
            for (w in stubs) {
                val r = shown.single { it.id == w.contentId }
                assertNotNull(r.opaque, w.name)
                assertTrue(r.opaque!!.raw.containsKey(WantStubs.STUB), "${w.name}: the row reads the lost line (Areas.detailsLost)")
                if (w.record == null) assertEquals(w.versions, r.versions, w.name)
                assertEquals(w.flags.keep, r.pinned, w.name)
            }
            assertTrue(lost.store.wants.none { it.asks == listOf(Ask.roads()) }, release)
            // The next start reads the new store whole: nothing lost again.
            val next = load(dir, release)
            assertFalse(next.counters.storeLost)
            assertEquals(lost.store.wants.map { it.id }, next.store.wants.map { it.id })
        }
    }

    @Test
    fun aWriteThroughTheRecordsKeepsTheWantsLocalIdAndAsksAndARemoveTakesIt() {
        val l = load(seed("v0.1.54"), "v0.1.54")
        // A second trip over the Skyline loop's corridor: the record shows the first trip alone; the want keeps both.
        val skyline = l.store.wants.single { it.name == "Skyline Trail loop" }
        val store = l.store.copy(wants = l.store.wants.map { if (it.id == skyline.id) it.withAsk(Ask.trip("t2other")).withAsk(Ask.USER) else it })
        val book = WantBook(Random(9))
        val records = LinkedHashMap(book.adopt(store).associateBy { it.id })
        assertFalse(book.sync(records.values), "nothing changed: nothing to save")
        val rec = records.getValue(skyline.contentId!!)
        assertEquals("t5k1l1ne", rec.tripId)
        records[rec.id] = rec.copy(state = "partial", bytes = 1234)
        assertTrue(book.sync(records.values))
        val w = book.store.wants.single { it.id == skyline.id }
        assertEquals(listOf(Ask.trip("t5k1l1ne"), Ask.trip("t2other"), Ask.USER), w.asks)
        assertEquals("partial", w.progress["state"])
        assertEquals(1234L, (w.progress["bytes"] as Number).toLong())
        assertEquals(store.saveCount + 1, book.store.saveCount)
        // A re-key to more detail (Areas.rekey with a raise): the same want, edited, holding what it had.
        val meadows = records.values.single { it.name == "Grand Canyon rim" }
        val local = book.localIdOf(meadows.id)
        val raised = meadows.area.withZooms(meadows.area.minZoom, meadows.area.maxZoom + 1, null)
        val n = meadows.copy(id = raised.id, area = raised.withName(meadows.name), raise = Areas.Record.Raise.of(meadows.area, false))
        val kept = LinkedHashMap<String, Areas.Record>()
        for ((k, v) in records) if (k == meadows.id) kept[n.id] = n else kept[k] = v
        book.rekeyed(meadows.id, n.id)
        assertTrue(book.sync(kept.values))
        val edited = book.store.wants.single { it.id == local }
        assertEquals(raised.id, edited.contentId)
        assertEquals(meadows.area.maxZoom, edited.holding?.zooms?.maxZoom)
        assertEquals(listOf(Ask.USER), edited.asks)
        // Its raise done (the record without it): the holding goes.
        kept[n.id] = n.copy(raise = null)
        assertTrue(book.sync(kept.values))
        assertNull(book.store.wants.single { it.id == local }.holding)
        // A Remove takes the want; the packs found by their files stay (no record shows them).
        val fileOnly = book.store.wants.filter { it.pack != null && it.area == null }.map { it.id }
        assertTrue(fileOnly.isNotEmpty())
        kept.remove(n.id)
        assertTrue(book.sync(kept.values))
        assertTrue(book.store.wants.none { it.id == local })
        assertEquals(fileOnly, book.store.wants.filter { it.pack != null && it.area == null }.map { it.id })
        // A new record makes a new want with its asks (a trip's corridor: a trip ask).
        val corridor = rec.copy(id = "a0123456789abcdef", tripId = "t3new", createdAt = t0)
        kept[corridor.id] = corridor
        assertTrue(book.sync(kept.values))
        assertEquals(listOf(Ask.trip("t3new")), book.store.wants.last().asks)
    }

    /** T573c: a trip's corridor that an earlier release made is that trip's after the update: another trip may share it, and it goes with the last. */
    @Test
    fun anEarlierReleasesCorridorIsItsTrips() {
        val d = seed("v0.1.54")
        repeat(2) { n -> // from the list as v0.1.54 has it, then from the wants written of it: v0.1.60's, as their format is the same since
            val book = WantBook(Random(9))
            var all: List<Areas.Record> = book.adopt(load(d, "v0.1.54").store).toList()
            val id = all.single { it.name == "Skyline Trail loop" }.id
            fun rec() = all.single { it.id == id }
            fun want() = book.store.wants.single { it.id == book.localIdOf(id) }
            assertTrue(onlyTrip(rec(), want(), "t5k1l1ne") && tripsAlone(rec(), want()), "$n: ${want().asks}")
            all = all.map { if (it.id == id) it.copy(tripId = "t2other") else it }
            book.sync(all)
            assertEquals(setOf("t5k1l1ne", "t2other"), tripsOf(rec(), want()))
            all = assertNotNull(book.endTrips(all, id, setOf("t5k1l1ne")))
            assertTrue(onlyTrip(rec(), want(), "t2other"))
            assertNull(book.endTrips(all, id, setOf("t2other")), "its last trip's end is its own")
        }
    }

    @Test
    fun theReconcileGivesAPackFileItsWantAndTakesTheWantOfAFileThatWent() {
        for (release in WantsFixtures.releases) {
            val l = load(seed(release), release)
            val book = WantBook(Random(11))
            book.adopt(l.store)
            val packs = WantsFixtures.packs(release)
            assertFalse(book.reconcilePacks(packs, emptySet()), release)
            // A pack pushed by adb: its own want, found by its file (no area, no record), off when the list beside the primary says so.
            val pushed = PackFile("bonneville-flats", PackBounds(-114.0, 40.7, -113.6, 41.0), WantDepths(13, 8, 14))
            assertTrue(book.reconcilePacks(packs + pushed, setOf("bonneville-flats")), release)
            val w = book.store.wants.single { it.pack == "bonneville-flats" }
            assertNull(w.area)
            assertTrue(w.flags.off)
            assertTrue("bonneville-flats" in book.offPacks())
            assertFalse(book.reconcilePacks(packs + pushed, emptySet()), "$release: once")
            // Its file gone: its want goes; a pack's want with a record stays when its file goes ("Not on this phone").
            assertTrue(book.reconcilePacks(packs, emptySet()), release)
            assertNull(book.store.wants.singleOrNull { it.pack == "bonneville-flats" })
            val recorded = book.store.wants.filter { it.pack != null && it.area != null }.map { it.pack }
            book.reconcilePacks(emptyList(), emptySet())
            assertEquals(recorded, book.store.wants.filter { it.pack != null }.map { it.pack }, release)
        }
    }

    @Test
    fun anOffMapIsListedBesideThePrimary() {
        // v0.1.54: mont-blanc's older record was off, glacier-waterton is in the list; the import keeps both off.
        val l = load(seed("v0.1.54"), "v0.1.54")
        assertEquals(setOf("mont-blanc", "glacier-waterton"), WantBook.offPacksOf(l.store))
        // A map with no record turned off and on: its want's flag.
        val book = WantBook()
        book.adopt(l.store)
        assertTrue(book.setFileOnlyOff("matterhorn", true))
        assertTrue("matterhorn" in book.offPacks())
        assertFalse(book.setFileOnlyOff("matterhorn", true))
        assertTrue(book.setFileOnlyOff("matterhorn", false))
        assertFalse(book.setFileOnlyOff("rainier-z13", true), "a map a record names is set through its record")
    }

    /** T573a: a save that the disk refused is made up for by the next, also when that one brings nothing new. */
    @Test
    fun aSaveThatFailedIsMadeUpForByTheNext() {
        val dir = seed(WantsFixtures.releases.first())
        val b = WantBook()
        val shown = b.adopt(load(dir, WantsFixtures.releases.first()).store)
        val f = files(dir)
        var full = false
        var n = 0
        val saves = WantSaves(b) { s -> if (full) throw java.io.IOException("full"); n++; f.save(s) }
        fun onDisk() = WantStore.decode(File(dir, WantStore.FILE).readText())
        saves.isSaved()
        saves.write(shown)
        assertEquals(0, n, "nothing changed")
        val renamed = shown.map { if (it === shown.first()) it.copy(name = "Rainier again") else it }
        full = true
        assertFailsWith<java.io.IOException> { saves.write(renamed) }
        assertFailsWith<java.io.IOException> { saves.write() }
        full = false
        saves.write(renamed)
        assertEquals(1 to b.store.saveCount, n to onDisk().saveCount)
        assertTrue(onDisk().wants.any { it.name == "Rainier again" })
        saves.write(renamed)
        saves.write()
        assertEquals(1, n)
    }

    /** T573a: a Remove or a change of detail that the disk refused: the wants are what they were, each with its own id, and are written once more, for the disk may have either. */
    @Test
    fun aListThatIsPutBackHasItsWantsBack() {
        val dir = seed(WantsFixtures.releases.first())
        val b = WantBook()
        val shown = b.adopt(load(dir, WantsFixtures.releases.first()).store)
        val f = files(dir)
        var full = false
        var n = 0
        val saves = WantSaves(b) { s -> n++; f.save(s); if (full) throw java.io.IOException("full") }
        saves.isSaved()
        val area = shown.first { it.pack == null && it.opaque == null }
        val local = b.localIdOf(area.id)
        val wants = b.store
        for (less in listOf(false, true)) {
            val was = b.state()
            full = true
            if (less) b.rekeyed(area.id, "less")
            assertFailsWith<java.io.IOException> { saves.write(if (less) shown.map { if (it === area) it.copy(id = "less", area = it.area.withZooms(8, 12, 11)) else it } else shown - area) }
            full = false
            n = 0
            saves.back(was)
            assertEquals(wants.wants, b.store.wants, "less $less")
            assertEquals(listOf(local, null), listOf(b.localIdOf(area.id), b.localIdOf("less")), "less $less")
            saves.write(shown)
            assertEquals(1, n, "less $less")
            assertEquals("${wants.wants}", "${WantStore.decode(File(dir, WantStore.FILE).readText()).wants}", "less $less") // as text: a number read from the file may be of another type
        }
    }
}
