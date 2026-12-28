package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T585: [FileAreas] on real files: the way of an opened file to an area, killed anywhere, and everything that must keep its copy. */
class ImportAreaTest {
    private val dir: File = Files.createTempDirectory("files").toFile()
    private val stores = ArrayList<BlockStore>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private class Killed : Error()

    /** The phone: its folders, its area list as saved, and starts of the app over them. */
    private inner class Phone(name: String) : FileAreas.Host {
        val root = File(dir, name)
        val imports = File(root, "imports")
        var list: MutableMap<String, String>? = LinkedHashMap() // id to name; null: it cannot be read
        var saves = true
        val whole = HashSet<String>()
        var reopened = 0
        var starts = 0
        var free = Long.MAX_VALUE
        var at: (FileAreas.Step, File) -> Unit = { _, _ -> }
        var rename: (File, File) -> Unit = ReplaceFile::atomicRename
        lateinit var store: BlockStore
        lateinit var files: FileAreas

        init { start() }

        fun start() {
            if (starts++ > 0) store.close()
            store = BlockStore(File(root, "blocks"), 4, { a, b -> rename(a, b) }, {}).also { stores += it }
            files = FileAreas(imports, store, this, start = "start$starts", free = { free }, at = { s, f -> at(s, f) })
        }

        override fun areas(): Set<String>? = list?.keys?.toSet()
        override fun record(a: FileAreas.Area): Boolean = saves.also { if (it) list?.put(a.id, a.name) }
        override fun reopen() { reopened++ }
        override fun isWhole(id: String) = id in whole
        override fun release(owner: String, files: BlockSet): Boolean {
            if (list == null) return false
            check(owner !in list!!)
            store.delete(store.all().filter { it.meta.owner == owner }.map { it.id })
            return true
        }
        override fun told(line: String) = Unit

        fun open(vararg from: File, name: String = "rainier") = files.add(from.map { incoming(it) }, name)

        private fun incoming(f: File): FileAreas.Incoming {
            val part = File(root, "part-${f.name}").also { root.mkdirs(); f.copyTo(it, overwrite = true) }
            val dem = "dem" in f.name
            return FileAreas.Incoming(part, if (dem) BlockLayer.ELEVATION else BlockLayer.MAP, f.name, f.name, BOX, 6, 12, "Someone's survey", f.lastModified(), null)
        }

        fun copy(a: FileAreas.Area) = files.copyOf(a, a.archives.single())
        fun x(id: String) = files.get(id)!!.archives.single()
        fun openMap(): Pack = files.mounts().single().vector!!.let { it.open("map") }
    }

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun write(name: String, seed: Int = 585): Pair<File, Map<Long, ByteArray>> {
        val dem = "dem" in name
        val r = Random(seed)
        val tiles = HashMap<Long, ByteArray>()
        for (z in 6..12) for (y in (719 shl 1 shr (12 - z))..(722 * 2 - 1 shr (12 - z))) for (x in (328 shl 1 shr (12 - z))..(331 * 2 - 1 shr (12 - z))) tiles[TileIds.fromZxy(z, x, y)] = r.nextBytes(100 + r.nextInt(2000))
        val w = PmtilesWriter(if (dem) TileType.PNG else TileType.MVT, if (dem) Compression.NONE else Compression.GZIP, Compression.GZIP, ::gzip, initialLeafSize = 64, maxHeadBytes = 600)
        for ((id, b) in tiles) w.addTile(id, if (dem) b else gzip(b))
        val to = File(dir, "download/$name").also { it.parentFile!!.mkdirs() }
        to.outputStream().use { out -> w.finish(ByteSink { out.write(it) }, """{"name":"Rainier"}""") }
        to.setLastModified(DATE)
        return to to tiles
    }

    private fun assertDraws(p: Pack, tiles: Map<Long, ByteArray>) {
        for ((id, b) in tiles) TileIds.toZxy(id).let { t -> assertContentEquals(b, p.tile(t.z, t.x, t.y), "$t") }
        assertEquals(tiles.keys.sorted(), (0..15).flatMap { p.ids(it) }.sorted())
    }

    private fun damage(f: File, at: Long = f.length() - 1) = java.io.RandomAccessFile(f, "rw").use { r -> r.seek(at); val b = r.read(); r.seek(at); r.write(b xor 1) }

    @Test
    fun theCopyGoesAtTheNextStartAndNothingElseDoes() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        val was = file.readBytes()
        val p = Phone("a")
        val a = p.open(file).area
        assertEquals<Map<String, String>?>(mapOf(a.id to "rainier"), p.list) // recorded before anything is unpacked
        assertTrue(p.store.all().isEmpty())
        p.openMap().use { assertDraws(it, tiles) } // drawn from the copy
        val identity = p.openMap().use { it.identity }
        p.files.work()
        assertNotNull(p.x(a.id).first)
        assertNull(p.x(a.id).second)
        assertEquals(setOf(a.id), p.store.all().map { it.meta.owner }.toSet())
        p.openMap().use { assertDraws(it, tiles); assertEquals(identity, it.identity) } // from the store
        repeat(3) { p.files.work() } // the same start never deletes
        assertTrue(p.copy(a).isFile)
        p.start()
        p.files.begin()
        assertFalse(p.copy(a).exists())
        assertTrue(p.x(a.id).gone)
        assertNotEquals(p.x(a.id).first!!.start, p.x(a.id).second!!.start)
        p.openMap().use { assertDraws(it, tiles) }
        repeat(2) { p.start(); p.files.begin() }
        p.openMap().use { assertDraws(it, tiles) }
        assertEquals(listOf(a.id), p.files.all().map { it.id })
        assertContentEquals(was, file.readBytes())
        assertEquals(DATE, file.lastModified())
    }

    /** At every write, rename and delete in turn: the app dies there. Never is there a moment when neither the copy nor the store has all of it. */
    @Test
    fun killedAnywhereNothingIsLost() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        var kill = 0
        var hit = true
        while (hit) {
            val p = Phone("kill$kill")
            hit = false
            var n = 0
            fun step() { if (!hit && n++ == kill) { hit = true; throw Killed() } }
            p.at = { _, _ -> step() }
            p.rename = { a, b -> step(); ReplaceFile.atomicRename(a, b) }
            fun run(what: () -> Unit) { try { what() } catch (e: Killed) { p.start(); if (p.files.all().isEmpty()) p.open(file) } }
            run { p.open(file) }
            run { p.files.begin() }
            repeat(3) {
                p.openMap().use { assertDraws(it, tiles) }
                p.start()
                run { p.files.begin() }
            }
            p.start()
            p.files.begin()
            val a = p.files.all().single()
            assertEquals(setOf(a.id), p.list!!.keys, "$kill")
            assertTrue(p.x(a.id).gone, "$kill: ${p.x(a.id)}")
            p.openMap().use { assertDraws(it, tiles) }
            assertEquals(listOf(a.id), p.imports.list()!!.toList())
            assertEquals(listOf("area.json"), File(p.imports, a.id).list()!!.toList())
            kill++
        }
        assertTrue(kill >= 20, "$kill")
    }

    /** Killed while the file is copied: only a part file, which is not this class's. While its folder is made: no area, and the folder goes. */
    @Test
    fun anUnfinishedFolderGoes() {
        val p = Phone("a")
        File(p.imports, "new-x").mkdirs()
        File(p.imports, "new-x/half.pmtiles").writeText("half")
        p.start()
        p.files.begin()
        assertTrue(p.imports.list()!!.isEmpty())
        assertTrue(p.list!!.isEmpty())
    }

    private fun unpacked(name: String): Triple<Phone, FileAreas.Area, Map<Long, ByteArray>> {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        val p = Phone(name)
        val a = p.open(file).area
        p.files.work()
        assertNotNull(p.x(a.id).first)
        return Triple(p, a, tiles)
    }

    private fun assertStays(p: Phone, a: FileAreas.Area, why: FileAreas.Stays?) {
        repeat(2) {
            p.start()
            p.files.begin()
            assertTrue(p.copy(a).isFile)
            assertEquals(why, p.x(a.id).stays)
            assertFalse(p.x(a.id).gone)
        }
    }

    @Test
    fun aFileChangedBetweenTheAccountsStays() {
        val (p, a, tiles) = unpacked("later")
        damage(p.copy(a))
        assertStays(p, a, FileAreas.Stays.CHANGED)
        p.openMap().use { assertDraws(it, tiles) } // the store has the file as it was
        // The same length and the same date: only the hash says it.
        val (q, b) = unpacked("quiet").let { it.first to it.second }
        q.copy(b).let { f -> val t = f.lastModified(); damage(f); f.setLastModified(t) }
        assertStays(q, b, FileAreas.Stays.CHANGED)
    }

    /** The right bytes again, under another date: hashed, and it goes on. */
    @Test
    fun anotherDateAloneIsNoChange() {
        val (p, a) = unpacked("a").let { it.first to it.second }
        p.copy(a).setLastModified(DATE + 5000)
        p.start()
        p.files.begin()
        assertTrue(p.x(a.id).gone)
    }

    @Test
    fun withoutTheAreaListNothingGoes() {
        val (p, a) = unpacked("a").let { it.first to it.second }
        val list = p.list
        p.list = null
        assertStays(p, a, null)
        p.list = list
        p.start()
        p.files.begin()
        assertTrue(p.x(a.id).gone)
        // Nor is anything unpacked for an area that the list does not have.
        val q = Phone("b")
        q.saves = false
        val b = q.open(write("rainier-outdoors.pmtiles").first).area
        q.files.work()
        assertTrue(q.store.all().isEmpty() && q.copy(b).isFile)
        q.saves = true
        q.start()
        q.files.begin()
        assertEquals<Map<String, String>?>(mapOf(b.id to "rainier"), q.list)
        assertNotNull(q.x(b.id).first)
    }

    /** The list was lost: the area comes back by its name, its map with it. */
    @Test
    fun aLostListGetsItsAreasBack() {
        val (p, a, tiles) = unpacked("a")
        p.files.rename(a.id, "My mountain")
        p.start(); p.files.begin()
        p.list = LinkedHashMap()
        p.start(); p.files.begin()
        assertEquals<Map<String, String>?>(mapOf(a.id to "My mountain"), p.list)
        p.openMap().use { assertDraws(it, tiles) }
    }

    @Test
    fun aFullPhoneSaysWhatItNeedsAndGoesOnLater() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        val p = Phone("a")
        p.free = 1000
        val a = p.open(file).area
        repeat(2) { p.files.work() }
        assertEquals(FileAreas.Stays.SPACE, p.x(a.id).stays)
        assertTrue(p.x(a.id).need > 1000)
        assertTrue(p.copy(a).isFile)
        p.openMap().use { assertDraws(it, tiles) }
        p.free = Long.MAX_VALUE
        p.files.work()
        assertNotNull(p.x(a.id).first)
        assertNull(p.x(a.id).stays)
        // Full at the note: nothing goes by what is not written.
        val q = Phone("b")
        q.open(file)
        q.at = { s, _ -> if (s == FileAreas.Step.NOTE) throw IOException("full") }
        q.files.work()
        assertNull(q.files.all().single().archives.single().first)
        q.at = { _, _ -> }
        q.start(); q.files.begin()
        assertNotNull(q.files.all().single().archives.single().first)
    }

    /** One tile that cannot be read costs itself alone, and the file stays for good. */
    @Test
    fun aDamagedTileKeepsTheFile() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        damage(file) // the end of the last tile
        val p = Phone("a")
        val a = p.open(file).area
        p.files.work()
        assertEquals(FileAreas.Stays.DAMAGED to 1L, p.x(a.id).let { it.stays to it.unread })
        assertNull(p.x(a.id).first)
        assertStays(p, a, FileAreas.Stays.DAMAGED)
        val lost = p.openMap().use { m -> tiles.count { (id, b) -> TileIds.toZxy(id).let { t -> runCatching { m.tile(t.z, t.x, t.y) }.getOrNull()?.contentEquals(b) != true } } }
        assertEquals(1, lost)
        assertEquals("1 tile of the file cannot be read" to OfflineMapList.Tone.PLAIN, OfflineMapList.fileLine(OfflineMapList.FileRow(p.files.get(a.id)!!)))
    }

    /** A block that went bad since the first account: it is read from the copy again, which goes a start later. */
    @Test
    fun aGapInTheStoreTakesTheFirstAccountBack() {
        val (p, a, tiles) = unpacked("a")
        val block = p.store.all().first { !it.isTrunkFile }
        p.store.delete(listOf(block.id))
        p.start()
        p.files.begin()
        assertTrue(p.copy(a).isFile)
        assertEquals("start2", p.x(a.id).first!!.start)
        p.openMap().use { assertDraws(it, tiles) }
        p.start()
        p.files.begin()
        assertTrue(p.x(a.id).gone)
    }

    @Test
    fun theSameFileTwiceIsOneArea() {
        val (p, a, tiles) = unpacked("a")
        val file = File(dir, "download/rainier-outdoors.pmtiles")
        val again = p.open(file, name = "another name")
        assertTrue(again.again)
        assertEquals(a.id to "rainier", again.area.id to again.area.name)
        p.start(); p.files.begin()
        assertTrue(p.x(a.id).gone)
        p.open(file) // the store has all of it: no copy comes back
        assertTrue(p.x(a.id).gone && !p.copy(a).exists())
        p.store.delete(listOf(p.store.all().first { !it.isTrunkFile }.id))
        p.open(file) // it has not: the file brings it back
        assertTrue(p.copy(a).isFile)
        p.files.work()
        p.openMap().use { assertDraws(it, tiles) }
        assertEquals(1, p.files.all().size)
        assertTrue(p.root.list()!!.none { it.startsWith("part-") })
    }

    @Test
    fun anotherFileOfTheSameNameIsAnAreaOfItsOwn() {
        val (p, a, tiles) = unpacked("a")
        val (other, others) = write("rainier-outdoors.pmtiles", seed = 7)
        val b = p.open(other).area
        assertEquals(listOf("rainier", "rainier 2"), p.files.all().map { it.name })
        assertEquals(listOf("rainier (file)", "rainier (file 2)"), p.files.all().map { it.mount })
        p.files.work()
        p.start(); p.files.begin()
        for ((id, t) in listOf(a.id to tiles, b.id to others)) p.files.mounts().single { it.name == p.files.get(id)!!.mount }.vector!!.open("m").use { assertDraws(it, t) }
        // One of them goes; the other stays whole.
        p.files.remove(a.id) { blocks -> assertFalse(blocks.isEmpty); p.list!!.remove(a.id); p.release(a.id, blocks); Unit to true }
        p.openMap().use { assertDraws(it, others) }
        assertFalse(File(p.imports, a.id).exists())
    }

    @Test
    fun terrainAndMapGoTogether() {
        val (dem, heights) = write("rainier-dem.pmtiles", 3)
        val (map, tiles) = write("rainier-outdoors.pmtiles")
        val p = Phone("a")
        val a = p.open(dem, map).area
        p.files.work()
        p.start(); p.files.begin()
        assertTrue(p.files.get(a.id)!!.archives.all { it.gone })
        val m = p.files.mounts().single()
        m.dem!!.open("d").use { assertDraws(it, heights) }
        m.vector!!.open("m").use { assertDraws(it, tiles) }
    }

    /** Killed between the list and the blocks, and with a list that was not saved. */
    @Test
    fun aRemovalIsFinishedOrTakenBack() {
        val (p, a, tiles) = unpacked("a")
        assertFailsWith<Killed> { p.files.remove<Unit>(a.id) { throw Killed() } }
        assertFalse(p.files.get(a.id)!!.removed)
        p.files.remove(a.id) { Unit to false } // the list still has it
        p.start(); p.files.begin()
        p.openMap().use { assertDraws(it, tiles) }
        p.files.remove(a.id) { p.list!!.remove(a.id); Unit to false }
        assertTrue(p.files.all().isEmpty())
        p.start(); p.files.begin()
        assertTrue(p.store.all().isEmpty() && p.imports.list()!!.isEmpty() && p.list!!.isEmpty())
    }

    @Test
    fun updateFromKeepsTheFileUntilTheNewAreaIsWhole() {
        val (p, a, tiles) = unpacked("a")
        assertFailsWith<IOException> { p.files.replace<Unit>(a.id, "new") { throw IOException("no source") } }
        assertTrue(p.files.givenUp().isEmpty())
        p.files.replace(a.id, "new") { p.list!!.remove(a.id); p.list!!["new"] = "rainier" }
        assertEquals(setOf(p.x(a.id).dataset, "map:rainier (file)"), p.files.givenUp())
        repeat(2) { p.start(); p.files.begin() }
        p.openMap().use { assertDraws(it, tiles) }
        assertEquals(setOf("new"), p.list!!.keys) // it does not come back on the list
        p.whole += "new"
        p.files.work()
        assertTrue(p.files.all().isEmpty() && p.store.all().isEmpty() && p.imports.list()!!.isEmpty())
        // Killed before the list was saved: the file's area is as it was.
        val (q, b) = unpacked("b").let { it.first to it.second }
        q.files.replace(b.id, "new") { }
        q.start(); q.files.begin()
        assertNull(q.files.get(b.id)!!.updating)
    }

    @Test
    fun aNoteThatCannotBeReadIsLeftAlone() {
        val (p, a) = unpacked("a").let { it.first to it.second }
        File(p.imports, "${a.id}/area.json").writeText("{")
        p.start(); p.files.begin()
        assertEquals(listOf(a.id), p.files.unreadable)
        assertTrue(p.copy(a).isFile && p.store.all().isNotEmpty())
        assertFailsWith<IllegalStateException> { p.open(File(dir, "download/rainier-outdoors.pmtiles")) }
        assertTrue(p.copy(a).isFile)
    }

    /** What an older app reads: an area of a map it has no file of, for which it asks no source. */
    @Test
    fun theRecordAsksNothingInAnyApp() {
        val a = unpacked("a").second
        val r = MapFiles.recordOf(a)
        val back = Areas.Record.parse(r.json())
        assertEquals(listOf<Any?>(a.id, "rainier", "rainier (file)", "done", null), listOf(back.id, back.name, back.pack, back.state, back.source))
        assertEquals(FileAreas.parse(io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.encode(a.json())), a)
        assertTrue(FileAreas.isMount(back.pack) && !FileAreas.isMount("rainier") && !FileAreas.isMount(null))
        assertFalse(io.github.jasondorjeshort.dystopo.packs.PackNames.isValidName(a.mount)) // no pack is ever called that
    }

    @Test
    fun theRowSaysWhatTheFileIs() {
        val a = unpacked("a").let { (p, a) -> p.files.get(a.id)!! }
        fun row(area: FileAreas.Area, percent: Int? = null, from: String? = "your server") =
            OfflineMapList.rows(OfflineMapList.Inputs(records = listOf(MapFiles.recordOf(area)), files = mapOf(area.id to OfflineMapList.FileRow(area, percent)), updateFrom = from)).single()
        fun with(f: (FileAreas.Archive) -> FileAreas.Archive) = a.copy(archives = a.archives.map(f))
        val r = row(a)
        assertEquals("area:${a.id}", r.id)
        assertEquals(OfflineMapList.SAVED to null, r.state to r.stateLine)
        assertTrue("From the file rainier-outdoors.pmtiles" in r.detail && "Someone's survey" in r.detail && OfflineMapList.NEVER_CLEARED in r.detail)
        assertEquals(listOf("Show on map", "Update from your server", "Rename", OfflineMapList.EDIT_SHAPE, "Remove"), r.actions)
        assertTrue(OfflineMapList.asksBeforeRemove(r))
        assertFalse(row(a, from = null).actions.any { it.startsWith(OfflineMapList.UPDATE_FROM) })
        assertEquals("Adding the file: 40%", row(a, 40).stateLine)
        assertEquals("Adding the file", row(with { it.copy(first = null) }).stateLine)
        assertEquals("Needs 1.0 GB free to finish. The map works meanwhile.", row(with { it.copy(first = null, stays = FileAreas.Stays.SPACE, need = 1L shl 30) }).stateLine)
        assertEquals("1,200 tiles of the file cannot be read", row(with { it.copy(first = null, stays = FileAreas.Stays.DAMAGED, unread = 1200) }).stateLine)
        assertNull(row(with { it.copy(stays = FileAreas.Stays.MISSING) }).stateLine) // the store has it all
        val utc = java.time.ZoneOffset.UTC
        assertEquals("File of Nov 14, 2023", OfflineMapList.fileDateLine(a, Locale.US, utc))
        assertEquals("Map data of Nov 14, 2023", OfflineMapList.fileDateLine(a.copy(dataMs = DATE), Locale.US, utc))
        val new = MapFiles.successorOf(a)
        assertEquals(8 to 12, new.minZoom to new.maxZoom)
        assertTrue("file of Nov 14, 2023" in OfflineMapList.updateLoses(a, new, Locale.US, utc))
        assertTrue("detail past zoom 12 goes" in OfflineMapList.updateLoses(with { it.copy(maxZoom = 14) }, new, Locale.US, utc))
    }

    private companion object {
        const val DATE = 1_700_000_000_000
        val BOX = PackBounds(-122.5, 46.5, -121.5, 47.0)
    }
}
