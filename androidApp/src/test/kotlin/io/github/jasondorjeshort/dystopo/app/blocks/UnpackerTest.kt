package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.packs.PackDownloader
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackGap
import io.github.jasondorjeshort.dystopo.areas.UnpackRefusedException
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** T584: [Unpacker] on real files: whole, killed, out of space, resumed, and its account when the store is not what was written. */
class UnpackerTest {
    private val dir: File = Files.createTempDirectory("unpack").toFile()
    private val stores = ArrayList<BlockStore>()
    private val archive = File(dir, "map.pmtiles")

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private fun store(name: String, rename: (File, File) -> Unit = ReplaceFile::atomicRename) = store(File(dir, name), rename)
    private fun store(root: File, rename: (File, File) -> Unit = ReplaceFile::atomicRename) = BlockStore(root, 4, rename, {}).also { stores += it }

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun write(to: File, tiles: Map<Long, ByteArray>, type: TileType = TileType.MVT, metadata: String = """{"name":"Rainier","dystopo:profile":"outdoors"}""") {
        val gz = type == TileType.MVT
        val w = PmtilesWriter(type, if (gz) Compression.GZIP else Compression.NONE, Compression.GZIP, ::gzip, initialLeafSize = 64, maxHeadBytes = 600)
        for ((id, b) in tiles) w.addTile(id, if (gz) gzip(b) else b)
        to.outputStream().use { out -> w.finish(ByteSink { out.write(it) }, metadata) }
        to.setLastModified(1_700_000_000_000)
    }

    /** 36 blocks around Rainier to z12, and the zooms above them. */
    private fun map(r: Random = Random(584)): Map<Long, ByteArray> {
        val out = HashMap<Long, ByteArray>()
        for (z in 6..12) for (y in (719 shl 1 shr (12 - z))..(725 * 2 - 1 shr (12 - z))) for (x in (328 shl 1 shr (12 - z))..(334 * 2 - 1 shr (12 - z))) out[TileIds.fromZxy(z, x, y)] = r.nextBytes(100 + r.nextInt(3000))
        return out
    }

    private fun tree(root: File): Map<String, List<Byte>> = root.walk().filter { it.isFile }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readBytes().toList() }

    private fun assertComplete(a: UnpackAccount) = assertTrue(a.complete, "${a.missing} ${a.named} ${a.stored} of ${a.addressed} and ${a.headerTiles}")

    @Test
    fun theArchiveIsInTheStoreAndUntouched() {
        val tiles = map()
        write(archive, tiles)
        val was = archive.readBytes()
        val s = store("a")
        val u = Unpacker(s)
        val told = u.plan(archive, "area")
        val done = u.unpack(archive, "area")
        assertComplete(done.account)
        assertEquals(tiles.size.toLong(), done.account.stored)
        assertEquals(listOf<Any>(36, 0, true), listOf(done.writtenBlocks, done.keptBlocks, done.wroteTrunk))
        assertEquals(s.all().sumOf { it.bytes }, told.bytes)
        assertEquals(told, done.plan)
        assertEquals(setOf(1_700_000_000_000), s.all().map { it.fetchedAtMs }.toSet()) // the file's date, not today's
        assertContentEquals(was, archive.readBytes())
        assertEquals(1_700_000_000_000, archive.lastModified())
        // At a later start, and again: nothing to do, nothing changed.
        val before = tree(s.root)
        val again = Unpacker(store("a"))
        assertComplete(again.account(archive, "area"))
        assertEquals(0, again.plan(archive, "area").files)
        assertEquals(36 to 0, again.unpack(archive, "area").let { it.keptBlocks to it.writtenBlocks })
        assertEquals(before, tree(s.root))
        // Its area wants what it holds: 36 blocks, and the tiles above them.
        val wanted = again.wanted(BlockLayer.MAP, done.meta.dataset, "area")
        assertEquals(36, wanted.blocks(BlockLayer.MAP))
        assertEquals(tiles.keys.count { it < TileIds.zoomStart(11) }, wanted.trunkTiles(BlockLayer.MAP))
        assertTrue(again.wanted(BlockLayer.MAP, done.meta.dataset, "another").isEmpty)
        // The same file as another area is a delivery of its own.
        assertNotEquals(done.meta.id, u.unpack(archive, "other").meta.id)
        assertEquals(2 * 37, s.all().size)
    }

    /** The folder as a kill leaves it at the trunk file and at every tenth block, just before the rename and just after. */
    @Test
    fun killedAnywhereItEndsInTheSameStore() {
        write(archive, map())
        val kills = ArrayList<File>()
        var n = 0
        val whole = store("whole") { from, to ->
            val stop = n++ % 10 == 0
            fun copy() { if (stop) kills += File(dir, "kill${kills.size}").also { File(dir, "whole").copyRecursively(it) } }
            copy()
            ReplaceFile.atomicRename(from, to)
            copy()
        }
        Unpacker(whole).unpack(archive, "area")
        assertEquals(8, kills.size)
        val end = tree(whole.root)
        var kept = -1
        for (k in kills) {
            assertTrue(tree(k).size < end.size || k.walk().any { it.name.endsWith(".tmp") })
            val s = store(k)
            // The account of the half says what is not there yet.
            val half = Unpacker(s).account(archive, "area")
            assertFalse(half.complete)
            assertEquals(setOf(UnpackGap.NOT_STORED), half.missing.keys)
            assertEquals(half.addressed, half.stored + half.missing.values.sum())
            val left = Unpacker(s).plan(archive, "area")
            val done = Unpacker(s).unpack(archive, "area")
            assertComplete(done.account)
            assertEquals(end, tree(k))
            assertEquals(left.files, done.writtenBlocks + if (done.wroteTrunk) 1 else 0) // no more than what was missing
            assertTrue(done.keptBlocks >= kept)
            kept = done.keptBlocks
        }
        assertEquals(30, kept)
    }

    @Test
    fun aFullDiskHalfWayLosesNothingAndGoesOn() {
        write(archive, map())
        Unpacker(store("whole")).unpack(archive, "area")
        var n = 0
        val s = store("full") { from, to -> if (++n > 18) throw IOException("No space left on device") else ReplaceFile.atomicRename(from, to) }
        assertFailsWith<IOException> { Unpacker(s).unpack(archive, "area") }
        assertEquals(18, s.all().size)
        assertFalse(s.root.walk().any { it.name.endsWith(".tmp") })
        assertComplete(Unpacker(store("full")).unpack(archive, "area").account)
        assertEquals(tree(File(dir, "whole")), tree(File(dir, "full")))
        // Told first: a byte short, and nothing is written.
        val need = Unpacker(store("none")).plan(archive, "area").needBytes + Unpacker.RESERVE
        val e = assertFailsWith<NotEnoughSpaceException> { Unpacker(store("none"), { need - 1 }).unpack(archive, "area") }
        assertEquals(need to need - 1, e.needBytes to e.freeBytes)
        assertEquals(emptyMap(), tree(File(dir, "none")))
        assertComplete(Unpacker(store("none"), { need }).unpack(archive, "area").account)
    }

    /** T587: the space goes while it writes, at any moment: it stops above the reserve, says what is still to come, and goes on once there is room. */
    @Test
    fun theReserveIsKeptWhileItWrites() {
        write(archive, map())
        val whole = store("whole")
        Unpacker(whole).unpack(archive, "area")
        val reserve = Unpacker.RESERVE
        var looks = 0
        Unpacker(store("count"), { looks++; Long.MAX_VALUE }).unpack(archive, "area")
        val blocks = whole.all().count { !it.isTrunkFile }
        assertTrue(looks > blocks + 1, "$looks looks for $blocks blocks: the trunk file has its own")
        for (at in 2..looks) {
            val s = store("a$at")
            var n = 0
            val e = assertFailsWith<NotEnoughSpaceException>("$at of $looks") { Unpacker(s, { if (++n < at) Long.MAX_VALUE else reserve - 1 }).unpack(archive, "area") }
            assertEquals(at, n, "nothing is asked after it, so nothing written")
            assertFalse(s.root.walk().any { it.name.endsWith(".tmp") })
            val left = Unpacker(s).plan(archive, "area").needBytes
            assertTrue(left > 0)
            assertEquals(left + reserve to reserve - 1, e.needBytes to e.freeBytes)
            assertComplete(Unpacker(s, { left + reserve }).unpack(archive, "area").account)
            assertEquals(tree(File(dir, "whole")), tree(File(dir, "a$at")))
        }
        // All is there: no space is needed, so none is asked for.
        assertComplete(Unpacker(whole, { 0 }).unpack(archive, "area").account)
    }

    @Test
    fun stoppedByTheCallerOrAnInterruptItGoesOn() {
        write(archive, map())
        val s = store("a")
        for (at in listOf(3, 60)) {
            var n = 0
            assertFailsWith<IllegalStateException> { Unpacker(s).unpack(archive, "area") { _, _ -> check(++n < at) { "stopped" } } }
            n = 0
            assertFailsWith<IOException> { Unpacker(s).unpack(archive, "area") { _, _ -> if (++n == at) Thread.currentThread().interrupt() } }
            Thread.interrupted()
        }
        assertComplete(Unpacker(s).unpack(archive, "area").account)
    }

    /** What a dataset half there, damaged or changed gives: the account names it, another run mends it, and no file is deleted. */
    @Test
    fun theAccountIsWhatTheStoreGivesBack() {
        val tiles = map()
        write(archive, tiles)
        val s = store("a")
        val done = Unpacker(s).unpack(archive, "area")
        val gone = s.copies(BlockKey(BlockLayer.MAP, 11, 330, 720)).single()
        val torn = s.copies(BlockKey(BlockLayer.MAP, 11, 331, 722)).single()
        s.delete(gone.id)
        s.close()
        File(s.root, torn.id).let { f -> f.writeBytes(f.readBytes().also { it[it.size - 1]++ }) }
        // The unpacker's own store still thinks well of the torn one.
        assertEquals(12, s.copies(torn.key).single().copy.depth)
        val a = Unpacker(s).account(archive, "area")
        assertFalse(a.complete)
        assertTrue(a.worthRetrying)
        assertEquals(mapOf(UnpackGap.NOT_STORED to 5L, UnpackGap.DAMAGED to 1L), a.missing.toSortedMap().toMap())
        assertEquals(tiles.size - 6L, a.stored)
        val files = tree(s.root).keys
        val mended = Unpacker(s).unpack(archive, "area")
        assertComplete(mended.account)
        assertEquals(listOf(2, 34), listOf(mended.writtenBlocks, mended.keptBlocks))
        assertTrue(tree(s.root).keys.containsAll(files))
        assertEquals(2, s.copies(torn.key).size) // the torn one is the reconciler's to clear
        // The trunk file too.
        s.close()
        val trunk = s.all().single { it.isTrunkFile }
        File(s.root, trunk.id).let { f -> f.writeBytes(f.readBytes().also { it[64 + done.meta.raw.size + 3]++ }) }
        assertEquals(setOf(UnpackGap.DAMAGED), Unpacker(s).account(archive, "area").missing.keys)
        // Told as it is: the damaged one takes its space again, so a byte short is refused before anything is written.
        val told = Unpacker(s).plan(archive, "area")
        assertEquals(1 to trunk.bytes, told.files to told.bytes)
        assertFailsWith<NotEnoughSpaceException> { Unpacker(s, { told.needBytes + Unpacker.RESERVE - 1 }).unpack(archive, "area") }
        assertTrue(Unpacker(s).unpack(archive, "area").wroteTrunk)
        assertComplete(Unpacker(s).account(archive, "area"))
    }

    /** An old block with one tile damaged and a newer one without another: each tile is somewhere, and neither file has them all. */
    @Test
    fun twoHalvesOfABlockAreNotAWholeOne() {
        val tiles = map()
        write(archive, tiles)
        val s = store("a")
        val meta = Unpacker(s).unpack(archive, "area").meta
        val key = BlockKey(BlockLayer.MAP, 11, 331, 722)
        val old = s.copies(key).single()
        val whole = s.content(old)!!
        val y = whole.tiles.keys.min()
        val newer = s.commit(BlockContent(key, meta, whole.fetchedAtMs, whole.tiles - y))
        assertTrue(newer.fetchedAtMs > old.fetchedAtMs)
        s.close()
        File(s.root, old.id).let { f -> f.writeBytes(f.readBytes().also { it[it.size - 1]++ }) } // X, the last tile
        val a = Unpacker(s).account(archive, "area")
        assertEquals(mapOf(UnpackGap.NOT_STORED to 1L), a.missing)
        assertEquals(tiles.size - 1L, a.stored)
        assertFalse(a.complete)
        // A whole older one does not stand in for the newer either.
        val mended = Unpacker(s).unpack(archive, "area")
        assertEquals(1 to 35, mended.writtenBlocks to mended.keptBlocks)
        assertComplete(mended.account)
        // The older two cleared, as a reconciler would: nothing is lost.
        for (h in s.copies(key).sortedBy { it.fetchedAtMs }.dropLast(1)) s.delete(h.id)
        assertEquals(1, s.copies(key).size)
        assertComplete(Unpacker(s).account(archive, "area"))
        // The same with the older file whole: complete again only by a new one.
        s.commit(BlockContent(key, meta, 0, whole.tiles - y))
        assertFalse(Unpacker(s).account(archive, "area").complete)
        assertEquals(1, Unpacker(s).unpack(archive, "area").writtenBlocks)
        assertComplete(Unpacker(s).account(archive, "area"))
    }

    @Test
    fun oneAtATimeForAFolderHashedOnceAndCounted() {
        write(archive, map())
        val s = store("a")
        val u = Unpacker(s)
        val hash = u.dataset(archive)
        assertEquals(PackDownloader.sha256(archive), hash)
        val steps = ArrayList<Pair<Int, Int>>()
        var others = 0
        val done = u.unpack(archive, "area", dataset = hash) { n, of ->
            steps += n to of
            // Another store on the folder, by another way of writing its path; another folder is free.
            if (n == 5 && others++ == 0) {
                assertFailsWith<UnpackBusyException> { Unpacker(store(File(dir, "x/../a"))).unpack(archive, "area") }
                assertComplete(Unpacker(store("b")).unpack(archive, "area").account)
            }
        }
        assertTrue(others > 0)
        assertEquals(hash, done.meta.dataset)
        assertEquals(steps.sortedBy { it.first }, steps)
        assertEquals((0..36).toSet(), steps.map { it.first }.toSet())
        assertEquals(setOf(0, 36), steps.map { it.second }.toSet())
        assertTrue(steps.all { (n, of) -> n == 0 || of == 36 })
        assertComplete(u.account(archive, "area", hash))
        assertEquals(0, u.plan(archive, "area", hash).files)
        // Free again, after one that ended in an error too.
        assertFailsWith<IllegalStateException> { u.unpack(archive, "area") { _, _ -> error("stopped") } }
        assertEquals(36, u.unpack(archive, "area").keptBlocks)
        assertFailsWith<IllegalArgumentException> { u.unpack(archive, " ") }
    }

    /** The name comes to stand for another file while the first is open: what is written goes by the bytes that were read. */
    @Test
    fun theDatasetIsOfTheFileThatIsRead() {
        write(archive, map())
        val was = PackDownloader.sha256(archive)
        val other = File(dir, "other.pmtiles").also { write(it, map(Random(1))) }
        var swapped = false
        val s = store("a")
        val done = Unpacker(s).unpack(archive, "area") { _, _ ->
            // Not possible where an open file cannot be renamed over (Windows).
            if (!swapped) swapped = runCatching { Files.move(other.toPath(), archive.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        }
        assertEquals(was, done.meta.dataset)
        assertComplete(done.account)
    }

    @Test
    fun aHalfUnpackedByAnEarlierAppIsGoneOnWith() {
        write(archive, map())
        val s = store("a")
        val now = Unpacker(store("other")).unpack(archive, "area").meta
        // The same archive and owner under a record worded otherwise.
        val then = BlockMeta.of(now.dataset, now.version, BlockOrigin.FILE, "area", mapOf("name" to "as it was"))
        s.writeTrunk(BlockLayer.MAP, then, 5) { }
        val done = Unpacker(s).unpack(archive, "area")
        assertComplete(done.account)
        assertEquals(then, done.meta)
        assertEquals(setOf(then), s.all().map { it.meta }.toSet())
    }

    /** One directory entry that stands for every tile of the world from z0 to z9. */
    @Test
    fun aRunOfAWholeWorldIsWrittenInPages() {
        val count = TileIds.zoomStart(10) // 349,525
        write(archive, (0 until count).associateWith { ByteArray(700) { 1 } }, TileType.PNG, "{}")
        assertTrue(archive.length() < 2_000)
        val s = store("a")
        val u = Unpacker(s)
        val told = u.plan(archive, "area")
        val done = u.unpack(archive, "area")
        assertComplete(done.account)
        assertEquals(1L to count, done.account.entries to done.account.stored)
        assertEquals(told.bytes, s.all().single().bytes)
        assertTrue(told.needBytes > told.bytes + count * 48) // the index lies beside the file for a while
        assertEquals(1, s.root.walk().count { it.isFile })
    }

    /** T587: a tile that is a gzip of nothing has bytes, so it is a tile: stored, read back and counted like any other. */
    @Test
    fun aGzipOfNothingIsATile() {
        val tiles = map().toMutableMap()
        for (z in listOf(6, 12)) tiles[tiles.keys.first { TileIds.toZxy(it).z == z }] = ByteArray(0)
        write(archive, tiles)
        val a = Unpacker(store("a")).unpack(archive, "area").account
        assertComplete(a)
        assertEquals(tiles.size.toLong(), a.stored)
        assertEquals(a.headerTiles, a.addressed)
    }

    @Test
    fun whatIsNoArchiveIsRefusedAndKept() {
        archive.writeText("not a map")
        assertFailsWith<UnpackRefusedException> { Unpacker(store("a")).unpack(archive, "area") }
        assertTrue(archive.exists())
        assertFalse(File(dir, "a").exists())
    }
}
