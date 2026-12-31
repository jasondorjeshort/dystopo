package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseList
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseLog
import io.github.jasondorjeshort.dystopo.app.areas.WantBook
import io.github.jasondorjeshort.dystopo.app.areas.WantFiles
import io.github.jasondorjeshort.dystopo.app.areas.WantSaves
import io.github.jasondorjeshort.dystopo.app.areas.freeNamed
import io.github.jasondorjeshort.dystopo.app.areas.withPackAs
import io.github.jasondorjeshort.dystopo.app.packs.FileAreas
import io.github.jasondorjeshort.dystopo.app.packs.FilesPause
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.app.packs.MapMoves
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.app.storage.Storage
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantFlags
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.Directory
import io.github.jasondorjeshort.dystopo.pmtiles.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T587: [PackMigration] on real files: every pack an older app could have, killed anywhere, and all that must keep its file. The hash of every tile before and after. */
class PackMigrationTest {
    private val dir: File = Files.createTempDirectory("migration").toFile()
    private val stores = ArrayList<BlockStore>()
    private val claimed = PackSet.claimed

    @AfterTest
    fun cleanup() {
        PackSet.claimed = claimed
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private class Killed : Error()

    /** A phone with two packs folders, the app's own and one of the external storage, and the app's starts over it. A pack's record on the list is `pack:<name>`. [real]: the list is the app's own, with its files. */
    private inner class Phone(name: String, val real: Boolean = false) : FileAreas.Host, PackMigration.Host {
        val root = File(dir, "$name/app")
        val external = File(dir, "$name/external")
        val roots = listOf(root, external)
        val imports = File(root, "imports")
        var list: MutableMap<String, String>? = LinkedHashMap() // id to name; null: it cannot be read
        var whole = true // the list was not made again out of what else there was
        var saves = true
        val asks = HashMap<String, BlockSet>()

        /** The hash of each tile of each archive, by its path. */
        val tiles = HashMap<File, Map<Long, String>>()
        private var saved = 0L
        private lateinit var releases: ReleaseLog<Map<String, String>>
        private fun became(l: Map<String, String>) { list = LinkedHashMap(l) }
        private val saves0 = object : ReleaseList<Map<String, String>> {
            override val lock = Any()
            override fun list() = list?.toMap()
            override fun put(list: Map<String, String>, beside: Map<String, String>?) { became(list) }
            override fun has(list: Map<String, String>, record: String) = record in list
            override val nextCount get() = saved + 1
            override fun save() { if (!saves) throw IOException("not saved"); saved++ }
            override fun saved() = list?.let { ReleaseList.Saved(it.keys.toSet(), saved) }
            override val saveBytes = 100L
            override fun wanted(list: Map<String, String>) = list.keys.fold(BlockSet.EMPTY) { a, id -> a.plus(asks[id] ?: BlockSet.EMPTY) }
            override fun wanted(list: Map<String, String>, record: String) = asks[record] ?: BlockSet.EMPTY
        }

        private fun plan() = BlockPlan(
            saves0.wanted(list!!), saved, DATE + 1000, { k -> store.copies(k).map { it.copy } }, { null },
            ownWanted = { id -> if (files.get(id)?.removed?.not() ?: files.isUnread(id)) files.blocksOf(id) else asks[id]?.takeIf { _ -> id in list!! } }, givenUp = { files.isGivenUp(it) },
        )

        private fun freed() = releases.work { freeNamed(store, it, { plan() }, saves0.lock) }

        fun remove(id: String) = files.remove(id) { blocks ->
            val out = releases.act(ReleaseLog.Kind.REMOVE, id, owner = id, files = blocks) { it - id }
            freed()
            Unit to (out is ReleaseLog.Outcome.Done)
        }

        var free = Long.MAX_VALUE
        var step: (String) -> Unit = {}
        var sync: (File) -> Unit = {}
        var wants = WantBook(Random(7))
        private lateinit var wantSaves: WantSaves
        private var records: List<Areas.Record> = emptyList()
        var pace: () -> Unit = {}
        val busy = HashSet<String>()
        @Volatile var held = false
        /** T590: the turns asked for, which [work] takes one after the other. */
        val turns = ArrayDeque<Runnable>()
        lateinit var moves: MapMoves
        fun work() { while (true) (turns.removeFirstOrNull() ?: return).run() }
        var starts = 0
        lateinit var store: BlockStore
        lateinit var files: FileAreas
        lateinit var migration: PackMigration

        init { start() }

        fun start() {
            if (starts++ > 0) store.close()
            store = BlockStore(File(root, "blocks"), 4, { a, b -> step("rename ${b.name}"); ReplaceFile.atomicRename(a, b) }, { sync(it) }).also { stores += it }
            files = FileAreas(imports, store, this, start = "start$starts", free = { free }, pace = { pace() }, at = { s, f -> step("$s ${f.name}") })
            releases = ReleaseLog(File(root, "releases"), saves0)
            migration = PackMigration(files, this)
            turns.clear()
            moves = MapMoves(files, migration, { turns += it }, broke = { throw it })
            PackSet.claimed = files::claims
            if (real) readList()
        }

        /** As [Areas] reads its list, with the packs that are switched off. */
        private fun readList() {
            wants = WantBook(Random(7))
            val f = WantFiles(File(root, "areas"), { DATE }) { step("list $it") }
            val l = f.load(WantFiles.packFilesIn(roots), PackSet.storedOff(roots), Random(starts))
            for (n in WantBook.offPacksOf(l.store)) PackSet.storeOff(roots, n, true)
            whole = !l.counters.storeLost
            records = wants.adopt(l.store)
            wantSaves = WantSaves(wants) { f.save(it) }.also { it.isSaved() }
            list = records.associateTo(LinkedHashMap()) { it.id to it.name }
        }

        /** As [MapFiles] has it: the switch, and then [Areas.packBecomes]. */
        private fun become(a: FileAreas.Area) {
            val r = MapFiles.recordOf(a)
            PackSet.storeOff(roots, a.pack!!, false)
            step("between the switch and the list")
            records = withPackAs(records, a.pack!!, r)
            wants.packBecomes(a.pack!!, r.id, r.pack!!)
            wantSaves.write(records)
            list = records.associateTo(LinkedHashMap()) { it.id to it.name }
        }

        /** As the app's first screen has it. */
        fun begin() { files.begin(); migration.run() }

        override fun areas(): Set<String>? = list?.keys?.toSet()
        override fun listWhole() = whole && list != null
        override fun record(a: FileAreas.Area): Boolean {
            step("record")
            if (!saves) return false
            if (real) become(a) else a.pack?.let { PackSet.storeOff(roots, it, false); list?.remove("pack:$it") }
            list?.put(a.id, a.name)
            step("recorded")
            return true
        }
        override fun reopen() = Unit
        override fun isWhole(id: String) = false
        override fun release(owner: String, files: BlockSet): Boolean = (releases.release(ReleaseLog.Kind.FILE, files, owner = owner) is ReleaseLog.Outcome.Done).also { freed() }
        override fun told(line: String) = Unit
        override fun beside(copy: File) = listOf(File(copy.parentFile, "${copy.name}.graph")).filter { it.isFile }

        override fun packs() = PackSet.catalog(roots).map { p ->
            PackMigration.Found(
                p.name, list?.get("pack:${p.name}") ?: p.name, DATE,
                listOfNotNull(p.dem?.let { it to BlockLayer.ELEVATION }, p.vector?.let { it to BlockLayer.MAP }).map { (f, l) -> FileAreas.Incoming(f.absoluteFile, l, f.name, f.name, BOX, 6, 12, "", f.lastModified(), null) },
                unusable = p.files.firstOrNull { it.length() < PmtilesHeader.SIZE }?.let { "${it.name}: no header" },
            )
        }
        override fun isBusy(name: String) = name in busy
        override fun isHeld() = held
        override fun <T> alone(act: () -> T): T = act()

        fun put(name: String, seed: Int = 587, at: File = root, x0: Int = 328): File {
            val to = File(at, "packs/$name").also { it.parentFile!!.mkdirs() }
            val made = write(to, seed, x0)
            tiles[to] = made
            return to
        }

        fun area(pack: String) = files.all().single { it.pack == pack }

        /** Opens the maps as the app does and compares every tile of [these] files; how many. */
        fun assertReads(these: Collection<File> = tiles.keys, why: String = ""): Int {
            var n = 0
            PackSet.open(roots, mounts = files.mounts()).let { set ->
                try {
                    for (f in these) {
                        val open = set.regions.flatMap { listOfNotNull(it.dem, it.osm) }.filter { it.file == f }
                        assertTrue(open.isNotEmpty(), "$why: ${f.name} is not drawn; ${set.notOpened.map { it.line }}")
                        val p = open.first()
                        val want = tiles.getValue(f)
                        for ((id, hash) in want) TileIds.toZxy(id).let { t -> assertEquals(hash, p.tile(t.z, t.x, t.y)?.let(Sha256::hex), "$why: ${f.name} $t"); n++ }
                        assertEquals(want.keys.sorted(), (0..15).flatMap { p.ids(it) }.sorted(), "$why: ${f.name}")
                    }
                } finally { set.close() }
            }
            return n
        }

        fun line(a: FileAreas.Area) = OfflineMapList.fileLine(OfflineMapList.FileRow(files.get(a.id)!!, null))?.first
        fun detail(a: FileAreas.Area) = row(files.get(a.id)!!).detail
    }

    private fun row(a: FileAreas.Area) = OfflineMapList.rows(OfflineMapList.Inputs(records = listOf(MapFiles.recordOf(a)), files = mapOf(a.id to OfflineMapList.FileRow(a, null)), updateFrom = "your server")).single()

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun write(to: File, seed: Int, x0: Int, deepest: Int = 12, metadata: String = """{"name":"Rainier"}""", box: List<Double>? = null): Map<Long, String> {
        val dem = "dem" in to.name
        val r = Random(seed)
        val tiles = HashMap<Long, ByteArray>()
        fun at(v: Int, z: Int) = v shl deepest - 11 shr deepest - z
        fun last(v: Int, z: Int) = (v shl deepest - 11) - 1 shr deepest - z
        for (z in 6..deepest) for (y in at(719, z)..last(721, z)) for (x in at(x0, z)..last(x0 + 2, z)) if (box == null || io.github.jasondorjeshort.dystopo.packs.PackPrecedence.tileBounds(z, x, y).let { it.minLon < box[2] && it.maxLon > box[0] && it.minLat < box[3] && it.maxLat > box[1] }) tiles[TileIds.fromZxy(z, x, y)] = r.nextBytes(100 + r.nextInt(1000))
        val w = PmtilesWriter(if (dem) TileType.PNG else TileType.MVT, if (dem) Compression.NONE else Compression.GZIP, Compression.GZIP, ::gzip, initialLeafSize = 64, maxHeadBytes = 600)
        for ((id, b) in tiles) w.addTile(id, if (dem) b else gzip(b))
        to.outputStream().use { out -> ByteSink { out.write(it) }.let { s -> if (box == null) w.finish(s, metadata) else w.finish(s, metadata, box[0], box[1], box[2], box[3]) } }
        to.setLastModified(DATE)
        return tiles.mapValues { Sha256.hex(it.value) }
    }

    /** Everything the task names at once: what is whole goes at the second start, each tile of it as it was; the truncated file never does. */
    @Test
    fun everyKindOfPackIsAnAreaAndEveryTileIsAsItWas() {
        val p = Phone("all")
        val pair = listOf(p.put("rainier-dem.pmtiles", 1), p.put("rainier-outdoors.pmtiles", 2))
        val fine = p.put("fine-outdoors.pmtiles", 3)
        val terrain = p.put("terrain-dem.pmtiles", 4, x0 = 334)
        val old = p.put("older-osm.pmtiles", 5, x0 = 340)
        val outside = p.put("outside-outdoors.pmtiles", 6, p.external)
        val same = p.put("same-outdoors.pmtiles", 2) // the bytes of another pack's file
        val cut = p.put("cut-outdoors.pmtiles", 7).also { f -> RandomAccessFile(f, "rw").use { it.setLength(it.length() - 500) }; f.setLastModified(DATE) }
        val cutBytes = Sha256.hex(cut.readBytes())
        p.tiles.remove(cut)
        val graph = File(fine.parentFile, "${fine.name}.graph").also { it.writeText("graph") }
        PackSet.storeOff(p.roots, "fine", true)
        PackSet.storeActive(p.roots, "rainier")
        for (n in listOf("rainier", "fine")) p.list!!["pack:$n"] = "My $n"
        val before = p.assertReads()
        assertTrue(before >= 7 * 10, "$before")

        p.begin()
        assertTrue(PackSet.catalog(p.roots).isEmpty())
        assertEquals(emptyMap(), p.migration.kept)
        assertEquals(setOf("rainier", "fine", "terrain", "older", "outside", "same", "cut"), p.files.all().map { it.pack }.toSet())
        assertEquals(p.files.all().map { it.id }.toSet(), p.list!!.keys) // each in its pack's place
        assertEquals("My rainier", p.area("rainier").name)
        assertEquals(emptySet(), PackSet.storedOff(p.roots)) // the one that was off is used
        assertTrue(p.tiles.keys.all { it.isFile }, "the first account deletes nothing")
        assertEquals(before, p.assertReads())
        assertTrue(p.files.all().filter { it.pack != "cut" }.all { a -> a.archives.all { it.first != null } })
        repeat(2) { p.files.work(); p.migration.run() }
        assertTrue(p.tiles.keys.all { it.isFile }, "nor does anything else in the same start")
        PackSet.open(p.roots, mounts = p.files.mounts()).let { s -> try { assertEquals(p.area("rainier").mount, s.name) } finally { s.close() } } // still the primary one

        p.start()
        p.begin()
        assertTrue(p.tiles.keys.none { it.exists() })
        assertEquals(before, p.assertReads())
        assertTrue(graph.isFile) // for who takes it over
        repeat(2) { p.start(); p.begin() }
        assertEquals(before, p.assertReads())
        assertEquals(7, p.files.all().size)
        val c = p.area("cut")
        assertEquals(cutBytes, Sha256.hex(cut.readBytes()))
        assertEquals("cut-outdoors.pmtiles is incomplete and cannot be drawn", p.line(c))
        assertTrue(OfflineMapList.MAP_FILE_KEPT in p.detail(c) && "Remove" in row(c).actions)
        assertTrue(listOf(pair[0], pair[1], terrain, old, outside, same).none { it.exists() })
        println("T587: $before tiles of ${p.tiles.size} files hashed before and after")
    }

    /**
     * What the maps hold of every block is the same before, with the first account and with the files gone: which tiles count as whole, how deep, and which are listed. A box
     * that cuts tiles, and an elevation map with and without its edge tiles whole: a routing piece's key is made of just these. The files have the tiles their box
     * touches, as every writer of ours stores them.
     */
    @Test
    fun whatAMapHoldsOfABlockIsTheSameAsAnArea() {
        val box = listOf(-122.21, 46.97, -122.02, 47.10) // no tile's edge
        for (metadata in listOf("""{"name":"Rainier","source":"best","noDataMeters":0.0}""", """{"name":"Rainier","provenance":["openfreemap"]}""", """{"name":"Rainier"}""")) {
            val p = Phone("blocks${metadata.hashCode()}")
            for ((i, n) in listOf("rainier-dem.pmtiles", "rainier-outdoors.pmtiles").withIndex()) File(p.root, "packs/$n").let { it.parentFile!!.mkdirs(); p.tiles[it] = write(it, i, 328, 14, metadata, box) }
            fun held() = PackSet.open(p.roots, mounts = p.files.mounts()).let { s ->
                try {
                    val r = s.regions.single()
                    val blocks = p.tiles.values.flatMap { it.keys }.toSet().map { TileIds.toZxy(it) }.flatMap { t -> BlockLayer.entries.mapNotNull { BlockKey.of(it, t.z, t.x, t.y) } }.toSet()
                    blocks.associateWith { k -> r.holding.partsOf(k).single().let { h -> h.tiles to h.copy.depth } } to (0..15).map { z -> listOf(r.dem!!, r.osm!!).map { it.ids(z).sorted() } }
                } finally { s.close() }
            }
            val file = held()
            assertTrue(file.first.values.any { it.second != null } && file.first.values.any { it.second == null })
            p.begin()
            assertEquals(file, held(), "unpacked, $metadata")
            p.start()
            p.begin()
            assertTrue(p.tiles.keys.none { it.exists() })
            assertEquals(file, held(), "gone, $metadata")
        }
    }

    /** The app dies at every write, rename, delete and save in turn, of three starts: every tile is read at each start after it, and all ends the same. */
    @Test
    fun killedAnywhereEveryTileIsThere() {
        var kill = 0
        var hit = true
        while (hit) {
            val p = Phone("kill$kill")
            val f = listOf(p.put("rainier-dem.pmtiles", 1), p.put("rainier-outdoors.pmtiles", 2))
            p.list!!["pack:rainier"] = "Rainier"
            hit = false
            var n = 0
            var at = ""
            p.step = { s -> if (!hit && n++ == kill) { hit = true; at = s; throw Killed() } }
            repeat(4) {
                try { p.begin() } catch (e: Killed) { }
                p.start()
                p.assertReads(why = "$kill, $at")
                assertTrue(p.list!!.isNotEmpty(), "$kill, $at")
            }
            p.begin()
            p.start()
            p.begin()
            val a = p.files.all().single()
            assertEquals<Map<String, String>?>(mapOf(a.id to "Rainier"), p.list, "$kill, $at")
            assertTrue(a.archives.all { it.gone } && f.none { it.exists() }, "$kill, $at: ${a.archives.map { it.stays }}")
            assertEquals(listOf(a.id), p.imports.list()!!.toList(), "$kill, $at")
            p.assertReads(why = "$kill, $at")
            kill++
        }
        assertTrue(kill >= 20, "$kill")
        println("T587: killed at $kill steps")
    }

    /** T590: Storage's total is what the disk has, within 1%, while a map is a file, half unpacked, both, and an area alone; the figure is of a map file throughout. */
    @Test
    fun storageCountsAMapWhereverItLies() {
        val p = Phone("storage")
        for ((n, seed) in listOf("rainier-dem.pmtiles" to 1, "rainier-outdoors.pmtiles" to 2)) File(p.root, "packs/$n").let { it.parentFile!!.mkdirs(); p.tiles[it] = write(it, seed, 328, 14) }
        val seen = ArrayList<Triple<Long, Long, Long>>()
        fun count(stage: String) {
            val blocks = p.store.bytes
            val own = p.files.all().sumOf { blocks.files[it.id] ?: 0L }
            val f = Storage.FileBytes.of(p.roots.map { File(it, PackSet.PACKS_DIR) }.filter { it.isDirectory }, p.imports, own)
            assertEquals(0L, f.rest(blocks), "$stage: nothing here is another area's")
            val total = Storage.totalOf(listOf(mapOf("bytes" to f.all), mapOf("bytes" to f.rest(blocks))), derivedPinned = 0)
            val disk = p.roots.filter { it.isDirectory }.sumOf { r -> Storage.walk(r).apparentBytes }
            assertTrue(kotlin.math.abs(total - disk) <= disk / 100, "$stage: Storage says $total, the disk has $disk")
            println("T590: $stage: Storage $total, disk $disk")
            seen += Triple(f.inFolders, f.unpacked, total)
        }
        count("a file")
        var n = 0
        p.step = { s -> if (s.startsWith("rename") && ".json" !in s && ++n == 4) throw Killed() }
        try { p.begin() } catch (e: Killed) { }
        p.step = {}
        p.start()
        count("half unpacked")
        p.begin()
        count("unpacked, the file there")
        p.start()
        p.begin()
        assertTrue(p.tiles.keys.none { it.exists() })
        count("an area")
        val (file, half, both, area) = seen
        assertEquals(0L, file.second)
        assertTrue(half.second in 1 until both.second, "$seen")
        assertEquals(0L, area.first)
        assertEquals(both.second, area.second)
        assertTrue(both.third > file.third && area.third < both.third, "$seen")
    }

    @Test
    fun aFullPhoneKeepsThePackAndGoesOnLater() {
        val p = Phone("full")
        val f = p.put("rainier-outdoors.pmtiles")
        p.free = 0
        repeat(7) { p.begin(); p.start() } // more often than it tries a file that fails
        assertTrue(f.isFile && p.store.all().isEmpty())
        val a = p.area("rainier")
        assertTrue(p.line(a)!!.let { it.startsWith("Needs ") && it.endsWith(" free to finish. The map works meanwhile.") }, p.line(a))
        p.assertReads()
        p.free = Long.MAX_VALUE
        p.begin()
        assertNull(p.line(a))
        p.start()
        p.begin()
        assertFalse(f.exists())
        p.assertReads()
    }

    /** The disk is full, though the figure said otherwise. */
    @Test
    fun aWriteThatFailsKeepsThePack() {
        val p = Phone("enospc")
        val f = p.put("rainier-outdoors.pmtiles")
        var broken = true
        p.step = { s -> if (broken && s.startsWith("rename") && !s.contains("area.json")) throw IOException("No space left on device") }
        p.begin()
        val a = p.area("rainier")
        assertNull(a.archives.single().first)
        assertEquals(OfflineMapList.TIDYING_WAITS, p.line(a))
        p.assertReads()
        repeat(6) { p.start(); p.begin() }
        assertEquals(OfflineMapList.TIDYING_STOPPED, p.line(a)) // and tried no more
        assertTrue(f.isFile)
        broken = false
        p.assertReads()
    }

    /** T590: Remove of a map with one of its two files cut short says that the other goes too; of one file alone there is no other. */
    @Test
    fun removeOfAHalfDamagedMapSaysThatTheGoodFileGoesToo() {
        for (alone in listOf(false, true)) {
            val p = Phone("half-$alone")
            val dem = p.put("rainier-dem.pmtiles")
            if (!alone) p.put("rainier-outdoors.pmtiles", seed = 588)
            RandomAccessFile(dem, "rw").use { it.setLength(it.length() - 40) }
            p.begin()
            val a = p.area("rainier")
            assertEquals("rainier-dem.pmtiles is incomplete and cannot be drawn", p.line(a))
            assertEquals((if (alone) "" else "Its other file, which can be read, goes too. ") + "It cannot be brought back from this phone.", row(p.files.get(a.id)!!).removeWarns)
        }
    }

    /** A header that counts wrong: all of it can be read, and it stays. */
    @Test
    fun aWrongCountKeepsTheFile() {
        val p = Phone("count")
        val f = p.put("rainier-outdoors.pmtiles")
        RandomAccessFile(f, "rw").use { r -> r.seek(72); r.write(9) }
        f.setLastModified(DATE)
        repeat(3) { p.begin(); p.start() }
        val a = p.area("rainier")
        assertTrue(f.isFile)
        assertEquals(FileAreas.Stays.DAMAGED, a.archives.single().stays)
        assertEquals(OfflineMapList.FILE_FAULTY, p.line(a))
        assertTrue(OfflineMapList.MAP_FILE_WHOLE in p.detail(a))
        p.assertReads()
    }

    /** An entry of no bytes, which no writer of ours makes, is no tile of the store: the file stays. A gzip of nothing is one, and the file goes. */
    @Test
    fun anEntryOfNothingKeepsTheFileAndAGzipOfNothingDoesNot() {
        for (nothing in listOf(ByteArray(0), gzip(ByteArray(0)))) {
            val p = Phone("nothing${nothing.size}")
            val f = File(p.root, "packs/rainier-outdoors.pmtiles").also { it.parentFile!!.mkdirs() }
            val one = gzip("one".toByteArray())
            val ids = listOf(TileIds.fromZxy(12, 660, 1440), TileIds.fromZxy(12, 661, 1440)).sorted()
            val dir = Directory.encode(listOf(Entry(ids[0], 0, one.size, 1), Entry(ids[1], one.size.toLong(), nothing.size, 1)))
            val meta = """{"name":"Rainier"}""".toByteArray()
            val at = PmtilesHeader.SIZE.toLong()
            val head = PmtilesHeader(
                at, dir.size.toLong(), at + dir.size, meta.size.toLong(), at + dir.size + meta.size, 0, at + dir.size + meta.size, (one.size + nothing.size).toLong(), 2, 2, 2, true,
                Compression.NONE, Compression.GZIP, TileType.MVT, 12, 12, BOX.minLon, BOX.minLat, BOX.maxLon, BOX.maxLat, 12, -122.0, 46.8,
            )
            f.writeBytes(head.encode() + dir + meta + one + nothing)
            f.setLastModified(DATE)
            repeat(8) { p.begin(); p.start() }
            assertEquals(nothing.isEmpty(), f.isFile, "${nothing.size}: ${p.area("rainier").archives}")
            if (nothing.isEmpty()) assertNotNull(p.line(p.area("rainier")))
        }
    }

    /** A tile whose bytes do not decode: the file stays. */
    @Test
    fun aTileThatCannotBeReadKeepsTheFile() {
        val p = Phone("damaged")
        val f = p.put("rainier-outdoors.pmtiles")
        RandomAccessFile(f, "rw").use { r -> r.seek(r.length() - 1); val b = r.read(); r.seek(r.length() - 1); r.write(b xor 1) }
        f.setLastModified(DATE)
        repeat(3) { p.begin(); p.start() }
        assertTrue(f.isFile)
        assertEquals("1 tile of the file cannot be read", p.line(p.area("rainier")))
    }

    /** No start that cannot read the area list, or made it again, changes anything: not a pack, not one half on its way, not one before its delete. */
    @Test
    fun anUnreadableListStopsEverything() {
        for (stage in 0..1) for (lost in listOf(true, false)) {
            val p = Phone("list$stage$lost")
            val f = p.put("rainier-outdoors.pmtiles")
            if (stage == 1) p.begin()
            val list = p.list!!.toMap()
            fun tree() = p.root.walk().filter { it.isFile }.associate { it.path to Sha256.hex(it.readBytes()) }
            val was = tree()
            if (lost) p.list = null else p.whole = false
            repeat(2) { p.start(); p.begin() }
            assertEquals(was, tree())
            assertEquals(if (stage == 0) 1 else 0, PackSet.catalog(p.roots).size)
            p.assertReads()
            p.list = LinkedHashMap(list)
            p.whole = true
            repeat(3) { p.start(); p.begin() }
            assertFalse(f.exists())
            p.assertReads()
        }
    }

    /** The list cannot be saved: the pack is one no more, is drawn, and nothing is unpacked; the next pack is not begun. */
    @Test
    fun anUnsavedListUnpacksNothing() {
        val p = Phone("unsaved")
        val f = listOf(p.put("rainier-outdoors.pmtiles"), p.put("second-outdoors.pmtiles", 3))
        p.saves = false
        p.begin()
        assertEquals(1, p.files.all().size)
        assertTrue(p.store.all().isEmpty() && f.all { it.isFile })
        p.assertReads()
        p.saves = true
        repeat(3) { p.start(); p.begin() }
        assertTrue(f.none { it.exists() })
        p.assertReads()
    }

    /** An area drawn over the map: the map's row removed, that one keeps the tiles it asks for. */
    @Test
    fun removingTheRowKeepsWhatAnAreaOverItAsksFor() {
        val p = Phone("over")
        p.put("rainier-outdoors.pmtiles")
        repeat(2) { p.begin(); p.start() }
        val a = p.area("rainier")
        val blocks = p.store.all().filter { !it.isTrunkFile && !it.key.isTrunk }.map { it.key }
        val kept = blocks.first()
        assertTrue(blocks.size > 1)
        p.asks["circle"] = under(kept)
        p.list!!["circle"] = "circle"
        p.remove(a.id)
        assertEquals<Map<String, String>?>(mapOf("circle" to "circle"), p.list)
        assertEquals(listOf(kept), p.store.all().filter { !it.isTrunkFile && !it.key.isTrunk }.map { it.key })
        p.start()
        p.begin()
        assertTrue(p.store.copies(kept).isNotEmpty() && p.files.all().isEmpty())
    }

    /** What a circle of 100 m in the middle of block [k] asks for. */
    private fun under(k: BlockKey): BlockSet {
        val n = (1 shl k.z).toDouble()
        val lat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1 - 2 * (k.y + 0.5) / n))))
        return Blocks.wanted(listOf(AreaAsk(AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(lat, (k.x + 0.5) / n * 360 - 180)), 100.0), 8, 12), 12, null)))
    }

    /** Remove, killed at each step: the map does not come back as a pack, and takes its graph along; a file that came to its place since stays. */
    @Test
    fun aRemovedPackDoesNotComeBackAndAnotherFileInItsPlaceStays() {
        var kill = 0
        var hit = true
        while (hit) {
            val p = Phone("gone$kill")
            val f = p.put("rainier-outdoors.pmtiles")
            val graph = File(f.parentFile, "${f.name}.graph").also { it.writeText("graph") }
            p.begin()
            val a = p.area("rainier")
            hit = false
            var n = 0
            p.step = { if (!hit && n++ == kill) { hit = true; throw Killed() } }
            try { p.remove(a.id) } catch (e: Killed) { }
            p.start()
            p.begin()
            if (p.files.all().isNotEmpty()) { // killed before it was written down: still there, whole
                p.assertReads(why = "$kill")
                p.remove(p.area("rainier").id)
            }
            assertTrue(!f.exists() && !graph.exists() && p.list!!.isEmpty() && p.files.all().isEmpty(), "$kill")
            assertTrue(p.store.all().isEmpty(), "$kill")
            kill++
        }
        assertTrue(kill >= 3, "$kill")
        val p = Phone("another")
        p.put("rainier-outdoors.pmtiles")
        p.begin()
        val a = p.area("rainier")
        val f = p.put("rainier-outdoors.pmtiles", 9)
        f.setLastModified(DATE + 60_000)
        assertEquals(listOf("rainier"), PackSet.catalog(p.roots).map { it.name })
        p.remove(a.id)
        assertTrue(f.isFile)
        repeat(3) { p.start(); p.begin() }
        assertEquals(1, p.files.all().size)
        p.assertReads()
    }

    /** T590b: two maps that had one name after the other, both files gone: what was made beside that name is the newer one's, and stays when the older one goes; whichever goes first, it goes with the last. */
    @Test
    fun whatIsBesideTwoMapsOfOneNameGoesWithTheLast() {
        for (at in listOf("root", "external")) for (olderFirst in listOf(true, false)) {
            val p = Phone("two-$at-$olderFirst")
            val first = p.put("rainier-outdoors.pmtiles", at = if (at == "root") p.root else p.external)
            p.begin()
            assertTrue(p.files.holdsPack("rainier"), "its file is there still, in whichever folder")
            p.start()
            p.begin()
            assertTrue(!first.exists() && !p.files.holdsPack("rainier"))
            val older = p.area("rainier")
            val olderTiles = p.tiles.getValue(first)
            val second = p.put("rainier-outdoors.pmtiles", 9, at = if (at == "root") p.root else p.external, x0 = 340)
            val graph = File(second.parentFile, "${second.name}.graph").also { it.writeText("graph") }
            p.begin()
            p.start()
            p.begin()
            assertTrue(!second.exists() && graph.isFile)
            val newer = p.files.all().single { it.id != older.id }
            p.remove(if (olderFirst) older.id else newer.id)
            assertTrue(graph.isFile, "olderFirst $olderFirst")
            if (!olderFirst) p.tiles[first] = olderTiles
            p.assertReads()
            p.remove(if (olderFirst) newer.id else older.id)
            assertFalse(graph.exists())
            assertTrue(p.files.all().isEmpty() && p.store.all().isEmpty())
        }
    }

    /** What must not be taken now stays a pack: one that is still being downloaded, one that changes while it is hashed, one without a head. */
    @Test
    fun aPackThatIsNotAtRestStaysOne() {
        val p = Phone("rest")
        val f = p.put("rainier-outdoors.pmtiles")
        val none = File(p.root, "packs/none-outdoors.pmtiles").also { it.writeText("half a head") }
        p.busy += "rainier"
        p.begin()
        assertEquals(mapOf("none" to "none-outdoors.pmtiles: no header", "rainier" to PackMigration.DOWNLOADING), p.migration.kept)
        p.busy.clear()
        p.pace = { f.setLastModified(DATE + 2_000) }
        p.migration.run()
        assertEquals(setOf("none", "rainier"), p.migration.kept.keys)
        assertTrue(p.files.all().isEmpty() && p.store.all().isEmpty())
        p.pace = {}
        repeat(2) { p.start(); p.begin() }
        assertEquals(setOf("none"), p.migration.kept.keys)
        assertTrue(none.isFile && !f.exists())
        p.assertReads()
    }

    /** T590: a download that ends before the app's first screen moves nothing; that screen's own turn finds the map. */
    @Test
    fun aMapThatArrivesBeforeTheFirstScreenIsFoundByIt() {
        val p = Phone("early")
        p.put("rainier-outdoors.pmtiles")
        p.moves.arrived()
        assertTrue(p.turns.isEmpty() && p.files.all().isEmpty())
        p.moves.begin()
        p.work()
        assertNull(p.line(p.area("rainier")))
        p.assertReads()
    }

    /** T590: a map that arrives while the start's own turn reads another one, which has its list of the maps already, has a turn after it. */
    @Test
    fun aMapThatArrivesDuringTheStartsTurnIsTaken() {
        val p = Phone("during")
        p.put("rainier-outdoors.pmtiles")
        var came = false
        p.pace = { if (!came) { came = true; p.put("bonneville-outdoors.pmtiles", 3, x0 = 380); p.moves.arrived() } }
        p.moves.begin()
        p.turns.removeFirst().run()
        assertEquals(listOf("rainier"), p.files.all().map { it.pack })
        p.assertReads(why = "between the turns")
        p.work()
        assertEquals(setOf<String?>("rainier", "bonneville"), p.files.all().map { it.pack }.toSet())
        assertTrue(p.files.all().all { p.line(it) == null })
        p.assertReads()
    }

    /** T590: an update takes the place of a file that is being hashed: neither is made an area by the old hash, and the new one is, at the call of its arrival. */
    @Test
    fun anUpdateDuringTheHashingIsTakenAsTheNewFile() {
        val p = Phone("replaced")
        val f = p.put("rainier-outdoors.pmtiles")
        var came = false
        p.pace = { if (!came) {
            came = true
            val part = File(p.root, "part-outdoors.pmtiles")
            p.tiles[f] = write(part, 99, 328)
            part.setLastModified(DATE + 5_000)
            try { ReplaceFile.atomicRename(part, f) } catch (e: IOException) { f.writeBytes(part.readBytes()); f.setLastModified(DATE + 5_000); part.delete() } // Windows does not replace an open file
            p.moves.arrived()
        } }
        p.moves.begin()
        p.turns.removeFirst().run()
        assertTrue(p.files.all().isEmpty() && f.isFile)
        assertEquals(setOf("rainier"), p.migration.kept.keys)
        p.assertReads(why = "between the turns")
        p.work()
        assertNull(p.line(p.area("rainier")))
        p.start(); p.begin()
        assertFalse(f.exists())
        p.assertReads()
    }

    /** T590: while a download waits or runs no map file takes more room than its own, and each is drawn; what was held, also in the middle, goes on by itself after the last one. */
    @Test
    fun whileADownloadIsNotOverNothingIsUnpacked() {
        val p = Phone("held")
        val f = p.put("rainier-outdoors.pmtiles")
        p.held = true
        p.moves.begin()
        p.moves.arrived() // the first of two is done
        p.work()
        assertTrue(f.isFile && p.files.all().isEmpty() && p.store.all().isEmpty())
        assertEquals(mapOf("rainier" to PackMigration.HELD), p.migration.kept)
        p.assertReads(why = "held")

        p.held = false
        var n = 0
        p.step = { s -> if (s.startsWith("rename") && ".json" !in s && ++n == 4) p.held = true } // another one is asked for
        p.moves.arrived()
        p.work()
        p.step = {}
        val a = p.area("rainier")
        val some = p.store.all().size
        assertTrue(some > 0 && a.archives.single().let { it.first == null && it.stays == null && it.tries == 0 }, "$some ${a.archives}")
        assertEquals("Tidying this map goes on once the downloads end.", OfflineMapList.fileLine(OfflineMapList.FileRow(a, null, held = true))?.first)
        p.assertReads(why = "held in the middle")
        p.moves.arrived()
        p.work()
        assertEquals(some, p.store.all().size, "still held")

        p.held = false
        p.free = 0
        p.moves.arrived()
        p.work()
        assertTrue(p.line(p.area("rainier"))!!.startsWith("Needs "))
        p.free = Long.MAX_VALUE
        p.moves.arrived() // the last one was cancelled: its parts made room
        p.work()
        assertNull(p.line(p.area("rainier")))
        assertTrue(p.store.all().size > some && f.isFile)
        p.assertReads(why = "unpacked")
        p.start(); p.begin()
        assertFalse(f.exists())
        p.assertReads()
    }

    /**
     * A folder of the store, or of the notes, whose names cannot be put on the disk: a power cut could take back what the accounts have read. The file
     * stays over as many starts as that lasts, also where the app that wrote the blocks is gone since.
     */
    @Test
    fun aFolderThatCannotBeSyncedKeepsTheFile() {
        for (which in listOf("all", "folder", "notes")) {
            val p = Phone("sync-$which")
            val f = listOf(p.put("rainier-dem.pmtiles", 1), p.put("rainier-outdoors.pmtiles", 2))
            fun fails(d: File): Boolean = when (which) {
                "all" -> true
                "notes" -> d == p.imports
                else -> d.parentFile?.parentFile == p.store.root // that of the map's blocks and its trunk file
            }
            p.sync = { if (fails(it)) throw IOException("Input/output error") }
            p.begin()
            assertTrue(p.area("rainier").archives.all { it.first != null }, which)
            p.start()
            repeat(3) {
                p.begin()
                assertTrue(f.all { it.isFile }, which)
                assertTrue(p.area("rainier").archives.none { it.gone }, which)
                p.assertReads(why = which)
                p.start()
            }
            var synced = 0
            p.sync = { synced++ }
            p.begin()
            assertTrue(f.none { it.exists() } && synced > 0, which)
            p.start()
            p.begin()
            p.assertReads(why = which)
        }
    }

    /** A file of the whole world says 85.0511 degrees, past what an area can have, and one may not say where it is: neither stops the list from being read and saved. */
    @Test
    fun theBoxOfAFileIsOneAnAreaCanHave() {
        val world = AreaShape.Box(-180.0, -AreaOfInterest.MAX_LAT, 180.0, AreaOfInterest.MAX_LAT)
        assertEquals(world, WantFiles.boxOfFile(PackBounds(-180.0, -85.051129, 180.0, 85.051129)))
        assertEquals(AreaShape.Box(BOX.minLon, BOX.minLat, BOX.maxLon, BOX.maxLat), WantFiles.boxOfFile(BOX))
        for (none in listOf(PackBounds(0.0, 0.0, 0.0, 0.0), PackBounds(170.0, 46.0, -170.0, 47.0), PackBounds(0.0, 86.0, 1.0, 87.0))) {
            assertNull(WantFiles.boxOfFile(none))
            val p = Phone("box${none.minLon}-${none.minLat}")
            p.put("rainier-outdoors.pmtiles")
            p.begin()
            assertEquals(world, MapFiles.recordOf(p.area("rainier").copy(box = none)).area.shape)
        }
    }

    /** The app's own list, with the map switched off: killed at each of its writes and between the switch and them, the area is on it once, on, asked for by the user. */
    @Test
    fun killedInTheSaveOfTheListItIsOnItOnce() {
        var kill = 0
        var hit = true
        val at = ArrayList<String>()
        while (hit) {
            val p = Phone("list$kill", real = true)
            val f = p.put("rainier-outdoors.pmtiles")
            PackSet.storeOff(p.roots, "rainier", true)
            p.start()
            assertTrue(p.wants.store.wants.single { it.pack == "rainier" }.flags.off)
            hit = false
            var n = 0
            p.step = { s -> if ((s.startsWith("list") || s.startsWith("between")) && !hit && n++ == kill) { hit = true; at += s; throw Killed() } }
            repeat(4) {
                try { p.begin() } catch (e: Killed) { }
                try { p.start() } catch (e: Killed) { p.start() }
                p.assertReads(why = "$kill, $at")
            }
            p.step = {} // a kill past the last write of these rounds is none: the loop ends
            p.begin()
            val a = p.files.all().single()
            assertEquals(listOf(a.id), p.list!!.keys.toList(), "$kill, $at")
            p.start()
            val w = p.wants.store.wants.single()
            assertEquals(Triple(a.mount, false, true), Triple(w.pack, w.flags.off, Ask.USER in w.asks), "$kill, $at")
            assertEquals(emptySet(), PackSet.storedOff(p.roots), "$kill, $at")
            assertFalse(f.exists(), "$kill, $at")
            p.assertReads(why = "$kill, $at")
            kill++
        }
        assertTrue(listOf("between the switch and the list", "list store", "list stubs").all { it in at }, "$at")
        println("T587: killed at $kill steps of the list: $at")
    }

    /** A note that cannot be written, the first one or a later one, or its second copy: nothing goes, and the next start does it. */
    @Test
    fun aNoteThatCannotBeWrittenKeepsTheFile() {
        for (name in listOf("NOTE new-", "NOTE area.json", "NOTE area.json.spare")) for (from in 1..2) {
            val p = Phone("note$from${name.takeLast(4)}${name.length}")
            val f = p.put("rainier-outdoors.pmtiles")
            if (from == 2) { p.begin(); p.start() }
            var failed = 0
            p.step = { s -> if (if (name.endsWith("-")) s.startsWith(name) else s == name) { failed++; throw IOException("No space left on device") } }
            p.begin()
            assertEquals(!name.endsWith("-") || from == 1, failed > 0, "$name $from")
            if (failed > 0) assertTrue(f.isFile, "$name $from")
            p.assertReads(why = "$name $from")
            p.step = {}
            repeat(3) { p.start(); p.begin(); p.assertReads(why = "$name $from") }
            assertFalse(f.exists(), "$name $from")
            assertEquals(1, p.files.all().size, "$name $from")
            assertEquals(listOf(p.area("rainier").id), p.imports.list()!!.toList(), "$name $from")
        }
    }

    /** One of the two notes damaged: the map is as it was, and the note is written again. Both: the file, if it is there, is a pack and becomes an area again. */
    @Test
    fun aDamagedNoteLosesNothing() {
        for (gone in listOf(false, true)) for (which in listOf(FileAreas.NOTE, FileAreas.SPARE)) {
            val p = Phone("mended-$gone-$which")
            val f = p.put("rainier-outdoors.pmtiles")
            p.begin()
            if (gone) { p.start(); p.begin() }
            assertEquals(!gone, f.isFile)
            val a = p.area("rainier")
            val note = File(p.imports, "${a.id}/$which").also { it.writeText("{") }
            p.start()
            assertEquals(emptyList(), p.files.unreadable)
            assertEquals(a, p.area("rainier"))
            p.assertReads()
            p.begin()
            assertEquals(a.id, FileAreas.parse(note.readText()).id)
            assertFalse(f.exists())
            p.assertReads()
        }
        val p = Phone("both")
        val f = p.put("rainier-outdoors.pmtiles")
        p.begin()
        val a = p.area("rainier")
        for (n in listOf(FileAreas.NOTE, FileAreas.SPARE)) File(p.imports, "${a.id}/$n").writeText("{")
        repeat(3) { p.start(); p.begin(); p.assertReads() }
        assertFalse(f.exists())
        val b = p.area("rainier")
        assertTrue(b.id != a.id && b.mount != a.mount)
        assertEquals(setOf(a.id, b.id), p.list!!.keys)
        assertEquals(listOf(a.id), p.files.unreadable)
        p.remove(a.id) // the row that cannot be read
        assertEquals(emptyList(), p.files.unreadable)
        assertEquals(setOf(b.id), p.store.all().map { it.meta.owner }.toSet())
        assertEquals(listOf(b.id), p.imports.list()!!.toList())
        p.start(); p.begin()
        p.assertReads()
    }

    /** Neither note could be read at one start, and both at the next: two areas are made of the one file. It stays until each has all of it, whichever is removed. */
    @Test
    fun aFileThatTwoAreasAreMadeOfStaysForBoth() {
        for (removed in listOf("none", "older", "newer")) for (files in listOf(listOf("rainier-outdoors.pmtiles"), listOf("rainier-dem.pmtiles", "rainier-outdoors.pmtiles"))) {
            val why = "$removed, ${files.size}"
            val p = Phone("two-$removed-${files.size}")
            val f = files.map { p.put(it) }
            p.begin()
            val a = p.area("rainier")
            assertTrue(a.archives.all { it.first != null }, why)
            val notes = listOf(FileAreas.NOTE, FileAreas.SPARE).map { File(p.imports, "${a.id}/$it") }
            val texts = notes.map { it.readText() }
            notes.forEach { it.writeText("{") }
            p.free = 0
            p.start(); p.begin()
            val b = p.area("rainier")
            assertTrue(b.id != a.id && b.archives.none { it.first != null }, why)
            notes.zip(texts) { n, text -> n.writeText(text) }
            p.start()
            assertEquals(setOf(a.id, b.id), p.files.all().map { it.id }.toSet(), why)
            when (removed) {
                "older" -> p.remove(a.id)
                "newer" -> p.remove(b.id)
                else -> {
                    repeat(3) { p.begin(); p.start() } // the older has two accounts, the newer none
                    assertTrue(p.files.get(a.id)!!.archives.all { it.second != null && !it.gone }, why)
                }
            }
            assertTrue(f.all { it.isFile }, why)
            p.assertReads(why = why)
            p.free = Long.MAX_VALUE
            p.begin()
            p.assertReads(why = why)
            repeat(2) { p.start(); p.begin() }
            assertTrue(f.none { it.exists() }, why)
            p.assertReads(why = why)
            p.start(); p.begin()
            val left = setOf(a.id, b.id) - when (removed) { "older" -> setOf(a.id); "newer" -> setOf(b.id); else -> emptySet() }
            assertEquals(left, p.files.all().map { it.id }.toSet(), why)
            assertEquals(left, p.store.all().map { it.meta.owner }.toSet(), why)
            assertTrue(p.files.all().all { x -> x.archives.all { it.gone && it.lost == 0L } }, why)
            for (id in left.drop(1)) p.remove(id)
            p.assertReads(why = "$why, one left")
        }
    }

    /** The debug pause knows two steps, ends when its file goes, and ends by itself where the file was left behind. */
    @Test
    fun thePauseOfTheTestIsOverByItself() {
        val f = File(dir, "pause/files-pause").also { it.parentFile!!.mkdirs() }
        val said = ArrayList<String>()
        var naps = 0L
        val pause = FilesPause(f, { said += it }, { naps += it; if (naps == 1000L) f.delete() })
        for (s in FileAreas.Step.entries.filter { it != FileAreas.Step.SECOND && it != FileAreas.Step.DELETE }) {
            f.writeText(s.name.lowercase())
            pause.at(s)
        }
        f.writeText("second")
        pause.at(FileAreas.Step.DELETE)
        assertEquals(0L to 0, naps to said.size)
        pause.at(FileAreas.Step.SECOND)
        assertEquals(1000L to 1, naps to said.size)
        f.writeText("delete")
        naps = 2000 // nobody takes the file away
        pause.at(FileAreas.Step.DELETE)
        assertEquals(2000 + FilesPause.MOST_MS, naps)
        assertFalse(f.exists())
        f.writeText("delete")
        pause.at(FileAreas.Step.DELETE)
        assertEquals(2000 + FilesPause.MOST_MS, naps)
    }

    /** The file is gone and neither note can be read: the row says so and warns before Remove; what is left stays until then, whatever else goes. */
    @Test
    fun aMapThatCannotBeReadStaysUntilItIsRemoved() {
        val p = Phone("unread")
        p.put("rainier-outdoors.pmtiles")
        repeat(2) { p.begin(); p.start() }
        val a = p.area("rainier")
        val r = MapFiles.recordOf(a)
        for (n in listOf(FileAreas.NOTE, FileAreas.SPARE)) File(p.imports, "${a.id}/$n").writeText("{")
        val held = p.store.all().map { it.path }.toSet()
        p.list!!["circle"] = "circle"
        p.asks["circle"] = under(p.store.all().first { !it.isTrunkFile && !it.key.isTrunk }.key)
        p.start(); p.begin()
        p.remove("circle")
        repeat(2) { p.start(); p.begin() }
        assertEquals(held, p.store.all().map { it.path }.toSet())
        val row = OfflineMapList.rows(OfflineMapList.Inputs(records = listOf(r), unreadableFiles = p.files.unreadable.toSet())).single()
        assertEquals("This map cannot be read now", row.stateLine)
        assertEquals("It cannot be brought back from this phone.", row.removeWarns)
        assertTrue(OfflineMapList.asksBeforeRemove(row))
        assertNull(OfflineMapList.rows(OfflineMapList.Inputs(records = listOf(r))).single().removeWarns) // another phone's list: it was never here
        p.remove(a.id)
        assertTrue(p.store.all().isEmpty() && p.imports.list()!!.isEmpty())
    }

    /** The storage with the file is taken out and put in again, at each stage: nothing is lost, and nothing tells the user to remove the map. */
    @Test
    fun aStorageThatIsAwayAndComesBack() {
        for (stage in 0..2) {
            val p = Phone("away$stage")
            val f = p.put("rainier-outdoors.pmtiles", at = p.external)
            if (stage == 0) p.free = 0
            p.begin()
            if (stage == 2) { // the second account made, the file kept
                p.start()
                p.sync = { throw IOException("Input/output error") }
                p.begin()
                p.sync = {}
                assertNotNull(p.area("rainier").archives.single().second)
            }
            p.free = Long.MAX_VALUE
            assertTrue(f.isFile, "$stage")
            val aside = File(p.external.parentFile, "aside")
            ReplaceFile.atomicRename(p.external, aside)
            repeat(2) { p.start(); p.begin() }
            val a = p.area("rainier")
            assertEquals(if (stage == 0) "The file of this map cannot be found. It may be on storage that is not connected." else null, p.line(a), "$stage")
            if (stage > 0) p.assertReads(why = "$stage")
            p.external.deleteRecursively()
            ReplaceFile.atomicRename(aside, p.external)
            p.assertReads(why = "$stage")
            repeat(3) { p.start(); p.begin(); p.assertReads(why = "$stage") }
            assertFalse(f.exists(), "$stage")
            assertEquals(listOf(a.id), p.files.all().map { it.id }, "$stage")
            assertNull(p.line(a), "$stage")
        }
    }

    /** Each file of the store in turn goes after the first account: the second one finds it, the file stays, and the map is unpacked anew. */
    @Test
    fun aBlockLostBetweenTheAccountsKeepsTheFile() {
        val names = Phone("names").let { p -> p.put("rainier-outdoors.pmtiles"); p.begin(); p.store.all().size }
        assertTrue(names >= 2, "$names")
        for (i in 0 until names) {
            val p = Phone("lost$i")
            val f = p.put("rainier-outdoors.pmtiles")
            p.begin()
            val h = p.store.all().sortedBy { it.path }[i]
            assertTrue(File(p.store.root, h.path).delete())
            p.start()
            p.begin()
            assertTrue(f.isFile, h.path)
            assertNull(p.area("rainier").archives.single().second)
            p.assertReads(why = h.path)
            p.start()
            p.begin()
            assertFalse(f.exists(), h.path)
            p.assertReads(why = h.path)
        }
    }

    /**
     * Every connection of a JVM asks the proxy selector first, `URL.openConnection` and `Socket` alike, and the app has no other way out: none is opened by
     * the whole of it, over the app's own list. What hears of a changed list in the app ([Areas]) is read here, and counted on a device by `packs-*`.
     */
    @Test
    fun nothingIsAskedOfTheNetwork() {
        val asked = ArrayList<String>()
        val was = java.net.ProxySelector.getDefault()
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> { synchronized(asked) { asked += "$uri" }; throw IllegalStateException("a request: $uri") }
            override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, e: IOException) = Unit
        })
        try {
            runCatching { java.net.URI("http://127.0.0.1:9/").toURL().openConnection().connect() }
            val first = asked.size
            assertTrue(first > 0, "the trap: $asked")
            runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", 9), 100) } }
            assertTrue(asked.size > first, "the trap: $asked")
            asked.clear()
            val p = Phone("offline", real = true)
            p.put("rainier-dem.pmtiles", 1)
            p.put("rainier-outdoors.pmtiles", 2)
            repeat(3) { p.start(); p.begin(); p.assertReads() }
            assertNull(io.github.jasondorjeshort.dystopo.app.areas.keptAsk(MapFiles.recordOf(p.area("rainier")))) // so the loop that fetches has nothing to do for it
            assertEquals(emptyList(), asked)
        } finally { java.net.ProxySelector.setDefault(was) }
        val areas = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/Areas.kt").readText()
        assertEquals(listOf("service.cache.recountPinned()"), Regex("onPinsChanged = \\{ (.*) \\}").findAll(areas).map { it.groupValues[1] }.toList())
        val becomes = areas.substringAfter("internal fun packBecomes(").substringBefore("\n    }")
        assertEquals(listOf("load", "withPackAs", "clear", "packBecomes", "changed"), Regex("(\\w+)\\(").findAll(becomes).map { it.groupValues[1] }.filter { it !in setOf("toList", "if", "for") }.toList())
    }

    @Test
    fun theRowsOfAMapFileNeverAskToOpenIt() {
        val p = Phone("rows")
        p.put("rainier-outdoors.pmtiles")
        p.begin()
        val a = p.area("rainier")
        fun with(f: (FileAreas.Archive) -> FileAreas.Archive) = a.copy(archives = a.archives.map(f))
        fun line(x: FileAreas.Area, percent: Int? = null) = OfflineMapList.fileLine(OfflineMapList.FileRow(x, percent))?.first
        assertEquals("Tidying this map: 40%", line(a, 40))
        assertEquals("Tidying this map", line(with { it.copy(first = null) }))
        assertNull(line(with { it.copy(stays = FileAreas.Stays.CHANGED) })) // the store has it all
        for (s in FileAreas.Stays.entries) assertFalse(line(with { it.copy(first = null, stays = s) })!!.contains("Open", ignoreCase = true), "$s")
        for (s in FileAreas.Stays.entries) assertFalse(line(with { it.copy(first = null, stays = s) })!!.contains("Remove"), "$s")
        assertEquals("Some of its map detail is missing. The rest still works.", line(with { it.copy(pieces = 9, lost = 1) }))
        assertEquals("All of its map detail is missing.", line(with { it.copy(pieces = 9, lost = 9) }))
        val two = a.copy(archives = a.archives.map { it.copy(pieces = 9, lost = 1) }.let { it + it.single().copy(layer = BlockLayer.ELEVATION) })
        assertEquals("Some of its map detail and elevation is missing. The rest still works.", line(two))
        assertEquals("Some of its map detail and all of its elevation is missing. The rest still works.", line(two.copy(archives = two.archives.map { if (it.layer == BlockLayer.MAP) it else it.copy(lost = 9) })))
        assertEquals("It cannot be brought back from this phone.", row(a).removeWarns)
        assertTrue(OfflineMapList.asksBeforeRemove(row(a)))
        assertFalse("again" in OfflineMapList.fileComesBack(a, setOf(BlockLayer.MAP)))
        assertFalse("open" in OfflineMapList.updateLoses(a, MapFiles.successorOf(a)))
        assertEquals("Rainier, 45%. Nothing is downloaded.", filesText("Rainier", 45))
        assertEquals("Rainier. Nothing is downloaded.", filesText("Rainier", null))
        assertEquals("Nothing is downloaded.", filesText(null, null))
    }

    /** On the list: one record and one want in the place of all that named the pack, asked for by all of them, on. */
    @Test
    fun theAreaTakesThePacksPlaceOnTheList() {
        val p = Phone("wants")
        p.put("rainier-outdoors.pmtiles")
        p.begin()
        val r = MapFiles.recordOf(p.area("rainier"))
        val older = r.copy(id = "a000000000000001", pack = "rainier", createdAt = 1, tripId = "t1")
        val newer = r.copy(id = "a000000000000002", pack = "rainier", createdAt = 2, tripId = "t2", off = true)
        val other = r.copy(id = "a000000000000003", pack = "other", createdAt = 3)
        val all = withPackAs(listOf(older, other, newer), "rainier", r)
        assertEquals(listOf(other.id to null, r.id to "t2"), all.map { it.id to it.tripId })
        assertEquals(all, withPackAs(all, "rainier", r)) // again after a kill
        fun want(id: String, pack: String, at: Long, vararg asks: Ask) = Want(id, pack, at, asks.toList(), pack = pack, flags = WantFlags(off = true))
        val book = WantBook(Random(1))
        book.adopt(WantStore(wants = listOf(want("w1", "rainier", 1, Ask.USER), want("w2", "other", 1, Ask.USER), want("w3", "rainier", 2, Ask.trip("t2")))))
        repeat(2) {
            book.packBecomes("rainier", r.id, r.pack!!)
            book.sync(listOf(r))
            val w = book.store.wants.single { it.pack == r.pack }
            assertEquals("w3", w.id)
            assertEquals(setOf(Ask.USER, Ask.trip("t2")), w.asks.toSet())
            assertFalse(w.flags.off)
            assertTrue(book.store.wants.none { it.pack == "rainier" })
        }
        assertTrue(book.store.wants.any { it.pack == "other" })
        // An older app reads a record of a map that it has no file of.
        assertEquals(r.pack, Areas.Record.parse(r.json()).pack)
        assertTrue(FileAreas.isMount(r.pack))
    }

    private companion object {
        const val DATE = 1_700_000_000_000
        val BOX = PackBounds(-122.5, 46.5, -121.5, 47.0)
    }
}
