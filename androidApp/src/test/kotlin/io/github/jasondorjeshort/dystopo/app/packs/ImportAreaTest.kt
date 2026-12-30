package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseList
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseLog
import io.github.jasondorjeshort.dystopo.app.areas.freeNamed
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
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

        /** What the areas of a source want, by id: those on the list that are no file's. */
        val asks = HashMap<String, BlockSet>()
        private var saved = 0L
        lateinit var releases: ReleaseLog<Map<String, String>>
        private fun became(l: Map<String, String>) { list = LinkedHashMap(l) }
        private val saves0 = object : ReleaseList<Map<String, String>> {
            override val lock = Any()
            override fun list() = list?.toMap()
            override fun put(list: Map<String, String>, beside: Map<String, String>?) = became(list)
            override fun has(list: Map<String, String>, record: String) = record in list
            override val nextCount get() = saved + 1
            override fun save() { if (!saves) throw IOException("not saved"); saved++ }
            override fun saved() = list?.let { ReleaseList.Saved(it.keys.toSet(), saved) }
            override val saveBytes = 100L
            override fun wanted(list: Map<String, String>) = list.keys.fold(BlockSet.EMPTY) { a, id -> a.plus(asks[id] ?: BlockSet.EMPTY) }
            override fun wanted(list: Map<String, String>, record: String) = asks[record] ?: BlockSet.EMPTY
        }

        /** As the app's loop has it ([MapFiles.blocksOf]). */
        fun plan(offer: (BlockKey) -> SourceOffer? = { null }) = BlockPlan(
            saves0.wanted(list!!), saved, DATE + 1000, { k -> store.copies(k).map { it.copy } }, offer,
            ownWanted = { id -> files.get(id)?.takeIf { !it.removed }?.let { files.blocksOf(id) } ?: asks[id]?.takeIf { _ -> id in list!! } }, givenUp = { files.isGivenUp(it) },
        )

        private fun freed() = releases.work { freeNamed(store, it, { plan() }, saves0.lock) }

        /** The row's Remove ([Areas.remove]). */
        fun remove(id: String) = files.remove(id) { blocks ->
            val out = releases.act(ReleaseLog.Kind.REMOVE, id, owner = id, files = blocks) { it - id }
            freed()
            Unit to (out is ReleaseLog.Outcome.Done)
        }

        fun removeNew() { releases.act(ReleaseLog.Kind.REMOVE, "new", files = asks["new"]!!) { it - "new" }; freed() }

        /** "Update from ...", up to the first block that comes; the new area asks for all of the file's ground. */
        fun update(id: String, by: String = "new") = files.replace(id, by) {
            asks[by] = files.blocksOf(id)
            list!![by] = "rainier"
            releases.act(ReleaseLog.Kind.FILE, id) { it - id }
        }

        /** A new block of the source for [key] is written, as the loop commits one; what went for it. */
        fun comes(key: BlockKey): List<String> {
            val meta = BlockMeta.of("server")
            val tiles = HashMap<Int, BlockTile>()
            val depth = saves0.wanted(list!!).depth(key)!!
            BlockTiles.forEach(key, depth) { z, x, y -> tiles[BlockTiles.index(key, z, x, y)] = if (key.layer == BlockLayer.MAP) BlockTile(NEW, MapSchema.OUTDOORS) else BlockTile(NEW) }
            val c = BlockContent(key, meta, DATE + 500, tiles)
            val act = plan { SourceOffer("server", BlockVersion()) }.commit(key, BlockCopy("", "server", depth, 9, fetchedAtMs = DATE + 500)) as CommitAct.Commit
            store.commit(c, act.frees.map { it.id })
            return act.frees.map { it.id }
        }
        fun blocks(owner: String) = store.all().filter { it.meta.owner == owner }.map { it.id }.toSet()
        fun keys(owner: String) = store.all().filter { it.meta.owner == owner && !it.isTrunkFile && !it.key.isTrunk }.map { it.key }.sortedBy { it.toString() }
        val whole = HashSet<String>()
        var reopened = 0
        var starts = 0
        var free = Long.MAX_VALUE
        var at: (FileAreas.Step, File) -> Unit = { _, _ -> }
        var pace: () -> Unit = {}
        var rename: (File, File) -> Unit = ReplaceFile::atomicRename
        var sync: (File) -> Unit = {}
        lateinit var store: BlockStore
        lateinit var files: FileAreas

        init { start() }

        fun start() {
            if (starts++ > 0) store.close()
            store = BlockStore(File(root, "blocks"), 4, { a, b -> rename(a, b) }, { sync(it) }).also { stores += it }
            files = FileAreas(imports, store, this, start = "start$starts", free = { free }, pace = { pace() }, at = { s, f -> at(s, f) })
            releases = ReleaseLog(File(root, "releases"), saves0)
        }

        override fun areas(): Set<String>? = list?.keys?.toSet()
        var listWhole = true
        override fun listWhole() = listWhole
        override fun record(a: FileAreas.Area): Boolean = saves.also { if (it) list?.put(a.id, a.name) }
        override fun reopen() { reopened++ }
        override fun isWhole(id: String) = id in whole
        override fun release(owner: String, files: BlockSet): Boolean {
            check(list == null || owner !in list!!)
            return (releases.release(ReleaseLog.Kind.FILE, files, owner = owner) is ReleaseLog.Outcome.Done).also { freed() }
        }
        override fun told(line: String) = Unit

        fun open(vararg from: File, name: String = "rainier") = files.add(from.map { incoming(it) }, name)

        fun incoming(f: File): FileAreas.Incoming {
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

    /** T587: the store's folders cannot be synced, in the start that wrote the blocks or a later one: the copy stays until one can. */
    @Test
    fun theCopyStaysWhileAFolderCannotBeSynced() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        val p = Phone("sync")
        p.sync = { throw IOException("Input/output error") }
        val a = p.open(file).area
        repeat(4) {
            p.files.begin()
            assertNotNull(p.x(a.id).first)
            assertTrue(p.copy(a).isFile && !p.x(a.id).gone, "$it")
            p.openMap().use { assertDraws(it, tiles) }
            p.start()
        }
        p.sync = {}
        p.files.begin()
        assertTrue(p.x(a.id).gone && !p.copy(a).exists())
        p.openMap().use { assertDraws(it, tiles) }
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
            assertEquals(listOf("area.json", "area.json.spare"), File(p.imports, a.id).list()!!.sorted())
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
        p.remove(a.id)
        assertTrue(p.blocks(a.id).isEmpty())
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
        assertTrue(p.store.all().none { p.files.isGivenUp(it.copy) })
        p.files.replace(a.id, "new") { p.list!!.remove(a.id); p.list!!["new"] = "rainier" }
        assertTrue(p.store.all().all { p.files.isGivenUp(it.copy) } && p.files.isGivenUp(BlockCopy("m", "map:rainier (file)", 12)))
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

    /** Two areas of one terrain file: an update of either, by real commits and a real release, takes nothing of the other. */
    @Test
    fun anUpdateTakesNothingOfAnotherAreaWithTheSameFile() {
        val dem = write("rainier-dem.pmtiles", 3).first
        val maps = listOf(write("rainier-outdoors.pmtiles").first.readBytes(), write("rainier-outdoors.pmtiles", 7).first.readBytes())
        for (updated in 0..1) {
            val p = Phone("shared$updated")
            val both = maps.map { m -> p.open(dem, File(dir, "download/rainier-outdoors.pmtiles").also { it.writeBytes(m) }).area }
            p.files.work(); p.start(); p.files.begin()
            val (gone, stays) = both[updated].id to both[1 - updated].id
            assertTrue(both.all { b -> p.files.get(b.id)!!.archives.all { it.gone } })
            assertEquals(1, both.map { b -> b.archive(BlockLayer.ELEVATION)!!.dataset }.toSet().size)
            val before = p.blocks(stays)
            p.update(gone)
            for (k in p.keys(gone)) assertEquals(p.store.files(k).filter { it.meta.owner == gone }.map { it.id }, p.comes(k), "$k")
            assertTrue(p.keys(gone).isEmpty())
            assertEquals(before, p.blocks(stays))
            p.whole += "new"
            p.files.work()
            assertNull(p.files.get(gone))
            assertEquals(before, p.blocks(stays))
            p.start(); p.files.begin()
            assertEquals(setOf(stays, "new"), p.list!!.keys)
            assertEquals(before, p.blocks(stays))
            p.remove(stays)
            // What the new area wants of it waits for that one, as with any other two over the same ground.
            p.removeNew()
            assertEquals(emptyList(), p.store.all().filter { it.meta.owner != null }.map { it.id })
            assertTrue(p.releases.open.isEmpty())
        }
    }

    /** The area in the file's place leaves before it is whole, or the whole list is lost: the file's area is back, with all that is left. */
    @Test
    fun anUpdateThatDoesNotEndGivesTheFileBack() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        for (gone in listOf(false, true)) for (come in listOf(0, 2)) for (lost in listOf(false, true)) {
            val said = "copy gone: $gone, came: $come, list lost: $lost"
            val p = Phone("back-$gone-$come-$lost")
            val a = p.open(file).area
            p.files.work()
            if (gone) { p.start(); p.files.begin() }
            assertEquals(gone, p.x(a.id).gone)
            p.update(a.id)
            val came = p.keys(a.id).take(come).onEach { p.comes(it) }
            assertEquals(come, came.size)
            val left = p.blocks(a.id)
            assertEquals(if (gone && come > 0) mapOf(BlockLayer.MAP to come.toDouble() / p.x(a.id).pieces) else emptyMap(), p.files.lostShare(p.files.get(a.id)!!), said)
            if (lost) { p.list = LinkedHashMap(); p.start(); p.files.begin() } else {
                p.removeNew()
                p.files.work()
            }
            assertEquals<Map<String, String>?>(mapOf(a.id to "rainier"), p.list, said)
            assertNull(p.files.get(a.id)!!.updating)
            assertTrue(p.blocks(a.id).containsAll(left), said)
            val part = gone && come > 0
            assertEquals(if (part) come.toLong() else 0L, p.x(a.id).lost, said)
            assertEquals(if (part) OfflineMapList.filePartLine(p.files.get(a.id)!!) else null, OfflineMapList.fileLine(OfflineMapList.FileRow(p.files.get(a.id)!!))?.first, said)
            if (part) p.openMap().use { m -> // what is left of it is drawn
                val held = tiles.filter { (id, b) -> TileIds.toZxy(id).let { t -> m.tile(t.z, t.x, t.y)?.contentEquals(b) == true } }
                assertTrue(held.size in 1 until tiles.size, said)
                p.open(file)
                p.files.work()
            }
            repeat(2) { p.openMap().use { assertDraws(it, tiles) }; p.start(); p.files.begin() }
            assertTrue(p.x(a.id).gone && p.x(a.id).lost == 0L, said)
            p.openMap().use { assertDraws(it, tiles) }
        }
    }

    /** The app's copy is there, but is another file by now: it brings nothing back, and what was replaced is counted as with no copy. */
    /** T590: a start that lost the area list touches no file, but what the user removes in it still gives the file's map back at once. */
    @Test
    fun aRemovalGivesTheFileBackThoughTheListWasLost() {
        val (p, a, _) = unpacked("given-back")
        p.listWhole = false
        p.update(a.id)
        p.files.giveBack("new")
        assertEquals(setOf("new"), p.list!!.keys, "the new area is on the list: it stays in the file's place")
        assertEquals("new", p.files.get(a.id)!!.updating)
        p.removeNew()
        p.files.work()
        assertEquals(emptySet(), p.list!!.keys, "the work of such a start does nothing")
        val had = p.blocks(a.id)
        p.files.giveBack("new")
        assertEquals(setOf(a.id), p.list!!.keys)
        assertNull(p.files.get(a.id)!!.updating)
        assertEquals(had, p.blocks(a.id), "nothing is deleted")
        assertTrue(p.reopened > 0)
    }

    @Test
    fun aChangedCopyBringsNothingBack() {
        val (p, a) = unpacked("a")
        damage(p.copy(a))
        assertStays(p, a, FileAreas.Stays.CHANGED)
        assertEquals(1.0, p.files.get(a.id)!!.heldShare)
        p.update(a.id)
        p.keys(a.id).take(2).forEach { p.comes(it) }
        val share = 2.0 / p.x(a.id).pieces
        assertEquals(mapOf(BlockLayer.MAP to share), p.files.lostShare(p.files.get(a.id)!!))
        p.removeNew()
        p.files.work()
        assertEquals(2L, p.x(a.id).lost)
        assertEquals(1 - share, p.files.get(a.id)!!.heldShare, 1e-9)
    }

    /** The new area is the one that may not change its id, from the tap until it is whole or gone. */
    @Test
    fun theAreaInAFilesPlaceIsKnownUntilItIsWhole() {
        for (whole in listOf(true, false)) {
            val (p, a) = unpacked("whole-$whole")
            fun replaces(id: String) = io.github.jasondorjeshort.dystopo.app.areas.replacesFile(id, p.files.all())
            assertFalse(replaces("new"))
            p.update(a.id)
            p.files.work()
            assertTrue(replaces("new") && !replaces(a.id))
            p.start(); p.files.begin()
            assertTrue(replaces("new"))
            if (whole) p.whole += "new" else p.removeNew()
            p.files.work()
            assertFalse(replaces("new"))
        }
    }

    /** Hence "open the files again" where an area is made of two. */
    @Test
    fun oneOfTwoFilesAloneIsAnotherArea() {
        val (dem, map) = write("rainier-dem.pmtiles", 3).first to write("rainier-outdoors.pmtiles").first
        val p = Phone("a")
        val both = p.open(dem, map).area.id
        assertNotEquals(both, p.open(map).area.id)
        assertEquals(both, p.open(map, dem).area.id)
    }

    /** "To have it back, open the file again": also while the new area is still on its way, beside which it then is. */
    @Test
    fun theFileOpenedAgainDuringAnUpdateIsBack() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        val p = Phone("a")
        val a = p.open(file).area
        p.files.work(); p.start(); p.files.begin()
        p.update(a.id)
        p.keys(a.id).take(2).forEach { p.comes(it) }
        val b = p.files.add(listOf(p.incoming(file)), "rainier", taken = setOf("rainier"))
        assertFalse(b.again)
        assertEquals<Map<String, String>?>(mapOf("new" to "rainier", a.id to "rainier 2"), p.list)
        p.files.work()
        p.openMap().use { assertDraws(it, tiles) }
        p.whole += "new"
        repeat(2) { p.start(); p.files.begin() }
        assertTrue(p.x(a.id).gone)
        p.openMap().use { assertDraws(it, tiles) }
    }

    /** One file is read, or waits for a screen in the middle of it: other areas come, are updated and go meanwhile. */
    @Test
    fun aFileBeingReadHoldsUpNoOther() {
        val p = Phone("a")
        val first = p.open(write("rainier-outdoors.pmtiles").first).area
        val second = p.open(write("rainier-outdoors.pmtiles", 7).first).area
        val waits = java.util.concurrent.CountDownLatch(1)
        val goes = java.util.concurrent.CountDownLatch(1)
        p.pace = { waits.countDown(); goes.await() }
        val worker = kotlin.concurrent.thread { p.files.work() }
        try {
            waits.await()
            val done = java.util.concurrent.CompletableFuture.supplyAsync {
                val third = p.open(write("rainier-outdoors.pmtiles", 8).first).area
                p.files.rename(third.id, "third")
                p.remove(second.id)
                p.update(third.id)
                third
            }.get(60, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(setOf(first.id, "new"), p.list!!.keys)
            assertEquals("new", p.files.get(done.id)!!.updating)
            assertNull(p.files.get(second.id))
        } finally {
            p.pace = {}
            goes.countDown()
            worker.join()
        }
        p.files.work()
        assertNotNull(p.x(first.id).first)
    }

    /** At every step of a removal, and of a file that comes again: neither a folder that refuses its file, nor a map that is not drawn. */
    @Test
    fun killedAnywhereInARemovalOrAReturn() {
        val (file, tiles) = write("rainier-outdoors.pmtiles")
        for (what in listOf("remove", "return", "taken back")) {
            var kill = 0
            var hit = true
            while (hit) {
                val p = Phone("$what$kill".replace(' ', '-'))
                val a = p.open(file).area
                p.files.work(); p.start(); p.files.begin()
                assertTrue(p.x(a.id).gone)
                if (what == "return") p.store.delete(listOf(p.store.all().first { !it.isTrunkFile }.id))
                if (what == "taken back") { p.update(a.id); p.comes(p.keys(a.id).first()); p.list!!.remove("new") }
                hit = false
                var n = 0
                var armed = true
                fun step() { if (armed && !hit && n++ == kill) { hit = true; throw Killed() } }
                p.at = { _, _ -> step() }
                p.rename = { x, y -> step(); ReplaceFile.atomicRename(x, y) }
                try {
                    when (what) { "remove" -> p.remove(a.id); "return" -> { p.open(file); p.files.work() }; else -> p.files.work() }
                } catch (e: Killed) {
                    p.start()
                    if (what == "return") p.openMap().use { m -> assertTrue(tiles.count { (id, b) -> TileIds.toZxy(id).let { t -> m.tile(t.z, t.x, t.y)?.contentEquals(b) == true } } > tiles.size / 2, "$kill") }
                }
                armed = false
                p.start()
                p.files.begin()
                assertTrue(p.files.unreadable.isEmpty(), "$what $kill")
                if (what != "remove" || p.list!!.isEmpty()) p.open(file)
                p.files.work()
                repeat(2) { p.openMap().use { assertDraws(it, tiles) }; p.start(); p.files.begin() }
                assertEquals(setOf(a.id), p.list!!.keys, "$what $kill")
                assertTrue(p.x(a.id).gone, "$what $kill")
                assertEquals(listOf(a.id), p.imports.list()!!.toList(), "$what $kill")
                kill++
            }
            assertTrue(kill >= 2, "$what: $kill")
        }
    }

    /** The launch opens the maps on the thread that draws: from the notes, without a listing of the store. */
    @Test
    fun theMapsAreOpenedWithoutAListingOfTheStore() {
        val (dem, map) = write("rainier-dem.pmtiles", 3).first to write("rainier-outdoors.pmtiles").first
        val p = Phone("a")
        val a = p.open(dem, map).area
        val copy = p.files.mounts().single().vector!!.open("m").use { it.metadata }
        p.files.work(); p.start(); p.files.begin()
        assertTrue(p.files.get(a.id)!!.archives.all { it.gone })
        p.start()
        val set = PackSet.open(listOf(p.root), mounts = p.files.mounts())
        assertEquals(listOf(a.mount), set.regions.map { it.name })
        assertEquals(copy, set.regions.single().osm!!.metadata)
        assertEquals("Rainier", copy["name"])
        assertNull(p.store.scanMs)
        set.close()
        val b = p.store.bytes
        assertEquals(mapOf(a.id to b.saved), b.files) // the budget's figure
    }

    @Test
    fun aNoteThatCannotBeReadIsLeftAlone() {
        val (p, a) = unpacked("a").let { it.first to it.second }
        for (n in listOf("area.json", "area.json.spare")) File(p.imports, "${a.id}/$n").writeText("{")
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
        assertEquals("Some of its map detail is missing. The rest still works. Open the file again to have it back.", row(with { it.copy(pieces = 9, lost = 2) }).stateLine)
        assertEquals("It cannot be brought back from this phone, unless you open the file again.", r.removeWarns) // T587
        for (s in FileAreas.Stays.entries) assertFalse("Remove" in row(with { it.copy(first = null, stays = s) }).stateLine!!, "$s")
        assertEquals("The map from your file comes back whole.", OfflineMapList.fileComesBack(a, emptySet()))
        assertEquals(
            "The map from your file comes back, but not whole: some of its map detail was replaced and is gone for good, unless you open the file again.",
            OfflineMapList.fileComesBack(a, setOf(BlockLayer.MAP)),
        )
        // Of two files: only both together are this area again.
        val two = a.copy(archives = a.archives + a.archives.single().copy(layer = BlockLayer.ELEVATION, pieces = 9, lost = 2))
        assertEquals("Some of its elevation is missing. The rest still works. Open the files again to have it back.", row(two).stateLine)
        assertEquals("It cannot be brought back from this phone, unless you open the files again.", row(two).removeWarns)
        assertEquals(
            "The map from your file comes back, but not whole: some of its map detail and some of its elevation were replaced and are gone for good, unless you open the files again.",
            OfflineMapList.fileComesBack(two, setOf(BlockLayer.ELEVATION, BlockLayer.MAP)),
        )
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
        val NEW = "new".toByteArray()
        val BOX = PackBounds(-122.5, 46.5, -121.5, 47.0)
    }
}
