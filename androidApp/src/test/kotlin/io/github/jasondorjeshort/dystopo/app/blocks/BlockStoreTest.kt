package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T570: [BlockStore] written, read, stopped at every step of a write, damaged, and with files of a newer format. */
class BlockStoreTest {
    private val dir: File = Files.createTempDirectory("blocks").toFile()
    private val root = File(dir, "blocks")
    private val stores = ArrayList<BlockStore>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private fun store(at: File = root, maxOpen: Int = 4, rename: (File, File) -> Unit = ReplaceFile::atomicRename, sync: (File) -> Unit = {}) =
        BlockStore(at, maxOpen, rename, sync).also { stores += it }

    private val map = BlockKey(BlockLayer.MAP, 11, 331, 722)
    private val v1 = BlockMeta.of("server", BlockVersion("v1", 1_000))
    private val v2 = BlockMeta.of("server", BlockVersion("v2", 2_000))

    private fun tiles(key: BlockKey, seed: Int, depth: Int = key.deepest) = Random(seed).let { r ->
        (0 until BlockTiles.whole(key, depth).count).associateWith { BlockTile(r.nextBytes(200), MapSchema.OUTDOORS) }
    }

    private fun block(key: BlockKey, meta: BlockMeta, seed: Int, at: Long = 10, depth: Int = key.deepest) = BlockContent(key, meta, at, tiles(key, seed, depth))

    private fun TileAnswer.here(): BlockTile = (this as TileAnswer.Here).tile

    /** Whether [s] holds [key] exactly as [c] has it, among its copies. */
    private fun holds(s: BlockStore, c: BlockContent): Boolean = s.copies(c.key).any { h ->
        h.meta == c.meta && s.content(h)?.let { b -> b.tiles.keys == c.tiles.keys && b.tiles.all { (i, t) -> t.bytes.contentEquals(c.tiles[i]!!.bytes) } } == true
    }

    @Test
    fun aBlockIsReadFromItsNameThenFromItsFile() {
        val c = block(map, v1, 1)
        val held = store().commit(c)
        assertEquals("osm/${v1.id}/11-331-722_14_2_10.dyb1", held.id)
        // Another start: the names say it all.
        val s = store()
        val copy = s.copies(map).single().copy
        assertEquals(held.copy, copy)
        assertEquals(listOf<Any?>("server", 14, BlockPick.RANK_OUTDOORS, BlockVersion("v1", 1_000), 10L, BlockOrigin.SOURCE), listOf(copy.dataset, copy.depth, copy.rank, copy.version, copy.fetchedAtMs, copy.origin))
        assertEquals(0, s.openFiles)
        val h = s.copies(map).single()
        BlockTiles.forEach(map) { z, x, y -> assertContentEquals(c.tiles[BlockTiles.index(map, z, x, y)]!!.bytes, s.tile(h, z, x, y).here().bytes) }
        assertEquals(TileAnswer.NotHere, s.tile(h, 14, 0, 0)) // another block's
        assertEquals(TileAnswer.NotHere, s.tile(h, 15, 331 shl 4, 722 shl 4)) // a level it does not have
        assertEquals(File(root, h.id).length(), h.bytes)
        assertEquals(emptyList(), s.copies(BlockKey(BlockLayer.MAP, 11, 332, 722)))
        // Trunk tiles are blocks of one.
        val z9 = BlockKey(BlockLayer.MAP, 9, 82, 180)
        s.commit(BlockContent(z9, v1, 10, mapOf(0 to BlockTile.NONE)))
        assertEquals(9, store().copies(z9).single().copy.depth)
        assertNull(store().let { it.tile(it.copies(z9).single(), 9, 82, 180) }.here().bytes)
    }

    /** What the disk holds after each step of replacing v1's block by v2's, had the app been killed there. */
    @Test
    fun stoppedAtEveryStepABlockIsTheOldOneOrTheNewOneWhole() {
        val old = block(map, v1, 1)
        val new = block(map, v2, 2, at = 20)
        val first = store().commit(old)
        val stops = LinkedHashMap<String, File>()
        fun stop(name: String, change: (File) -> Unit = {}) {
            val copy = File(dir, "stop-${stops.size}")
            root.copyRecursively(copy)
            change(copy)
            stops[name] = copy
        }
        fun tmp(at: File) = at.walk().single { it.name.endsWith(ReplaceFile.TMP_SUFFIX) }
        val s = store(
            rename = { from, to ->
                for (n in listOf(0L, 1L, 63L, 64L, 5_000L, from.length() - 1)) stop("short temporary file of $n") { c -> tmp(c).let { f -> f.writeBytes(f.readBytes().copyOf(n.toInt())) } }
                stop("not renamed")
                ReplaceFile.atomicRename(from, to)
            },
            sync = {
                if (stops.none { it.key == "renamed, the old one still there" }) {
                    stop("renamed, the old one still there")
                    // What a power cut can do to a name whose bytes never arrived, although it is synced first.
                    stop("renamed, a torn index") { c -> named(c, v2).let { f -> f.writeBytes(f.readBytes().copyOf(700)) } }
                }
            },
        )
        s.commit(new, listOf(first.id))
        stop("done")
        assertEquals(10, stops.size)
        for ((name, at) in stops) {
            val again = store(at)
            val whole = again.copies(map)
            val hasOld = holds(again, old)
            val hasNew = holds(again, new)
            val expected = when (name) {
                "done" -> false to true
                "renamed, the old one still there" -> true to true
                else -> true to false
            }
            assertEquals(expected, hasOld to hasNew, name)
            assertEquals(if (hasOld && hasNew) 2 else 1, again.copies(map).size, name)
            assertEquals(if (name.endsWith("torn index")) 1 else 0, again.trouble().aside.size, name)
            if (hasNew) assertEquals("v2", BlockPick.pick(whole.map { it.copy }, 14)!!.copy.version.name, name) // of two the newer
            assertFalse(at.walk().any { it.name.endsWith(ReplaceFile.TMP_SUFFIX) }, name)
        }
    }

    private fun named(at: File, meta: BlockMeta) = File(at, "osm/${meta.id}").listFiles()!!.single()

    @Test
    fun aWriteThatFailsLosesNothing() {
        val old = block(map, v1, 1)
        val first = store().commit(old)
        val s = store(rename = { _, _ -> throw IOException("refused") })
        assertFailsWith<IOException> { s.commit(block(map, v2, 2), listOf(first.id)) }
        assertTrue(holds(s, old))
        assertEquals(1, s.all().size)
        assertEquals(1, root.walk().count { it.isFile })
    }

    @Test
    fun whatIsReplacedStaysWhileTheFolderCannotBeSynced() {
        val old = block(map, v1, 1)
        val first = store().commit(old)
        var works = false
        val synced = ArrayList<File>()
        val s = store(sync = { synced += it; if (!works) throw IOException("no") })
        s.commit(block(map, v2, 2), listOf(first.id))
        assertTrue(holds(s, block(map, v2, 2)))
        assertTrue(holds(s, old))
        assertTrue(s.trouble().folderSyncErrors > 0)
        assertEquals(14, s.cut(s.copies(map).first { c -> c.id == first.id }, 13).let { s.copies(map).first { c -> c.id == first.id }.copy.depth }, "the whole one stays beside its cut")
        // Deletes sync the folder too, once for many.
        works = true
        synced.clear()
        val ids = s.copies(map).filter { it.meta == v1 }.map { it.id }
        assertEquals(2, ids.size)
        assertEquals(ids.toSet(), s.delete(ids))
        assertEquals(listOf(File(root, "osm/${v1.id}")), synced)
    }

    private fun flip(file: File, at: Int) = file.writeBytes(file.readBytes().also { it[at]++ })

    private val area = AreaOfInterest.around(AreaPoint(46.8529, -121.7604), 1000.0)
    private val wanted = Blocks.wanted(listOf(AreaAsk(area, 14, null)))
    private val key = wanted.walk().map { it.first }.first { !it.isTrunk }
    private fun missing(s: BlockStore) = !BlockPlan(wanted, 1, 100, { k -> s.copies(k).map { it.copy } }, { null }).met(key)

    @Test
    fun aDamagedTileCostsOnlyItselfAndASourcesBlockIsWantedAgain() {
        for (origin in listOf(BlockOrigin.SOURCE, BlockOrigin.FILE, BlockOrigin.PEER)) {
            val at = File(dir, "o-$origin")
            val meta = BlockMeta.of("d", BlockVersion("v1", 1_000), origin)
            val c = block(key, meta, 3)
            val file = File(at, store(at).commit(c).id)
            flip(file, file.length().toInt() - 1) // the last tile's last byte
            val s = store(at)
            assertFalse(missing(s)) // nothing has read it yet
            val h = s.copies(key).single()
            val (x, y) = (key.x shl 3) to (key.y shl 3)
            val changes = s.changes
            assertEquals(TileAnswer.Unreadable, s.tile(h, 14, x + 7, y + 7))
            assertEquals(TileAnswer.Unreadable, s.tile(h, 14, x + 7, y + 7))
            assertEquals(changes + 1, s.changes, "who keeps what it looked up is told once")
            for (i in 0 until 64 - 1) assertContentEquals(c.tiles[21 + i]!!.bytes, s.tile(h, 14, x + i % 8, y + i / 8).here().bytes)
            assertEquals(emptyList(), s.trouble().aside)
            assertEquals(1, s.trouble().damagedTiles.size)
            assertTrue(file.exists())
            val copy = s.copies(key).single().copy
            assertEquals(origin == BlockOrigin.SOURCE, missing(s), "$origin")
            assertEquals(if (origin == BlockOrigin.SOURCE) 13 else 14, copy.depth, "$origin")
            assertNull(s.content(h))
            // Reading the whole block finds it too.
            val again = store(at)
            assertNull(again.content(again.copies(key).single()))
            assertEquals(origin == BlockOrigin.SOURCE, missing(again), "$origin")
            again.close() // Windows deletes and renames no file another store has open
            // Less detail: not while a tile that stays is damaged, and yes without its level.
            assertNull(s.cut(h, 14))
            assertTrue(file.exists())
            if (origin == BlockOrigin.SOURCE) {
                val act = BlockPlan(wanted, 1, 100, { k -> s.copies(k).map { it.copy } }, { null }).commit(key, copy.copy(id = "arrived", depth = 14))
                s.commit(c, (act as CommitAct.Commit).frees.map { it.id })
                assertFalse(missing(s))
                assertFalse(file.exists())
                assertTrue(holds(s, c))
            } else assertEquals(13, s.cut(h, 13)!!.copy.depth)
        }
    }

    @Test
    fun aDamagedHeadSetsTheFileAsideButNotForAQuestion() {
        val other = BlockKey(BlockLayer.MAP, 11, 332, 722)
        store().run { commit(block(key, v1, 3)); commit(block(other, v2, 2)) }
        val file = File(root, store().copies(key).single().id)
        flip(file, 64 + 5 * 40) // the index
        val s = store()
        // Only asked what is held: it is not, and nothing has moved.
        assertEquals(emptyList(), s.copies(key))
        assertTrue(missing(s))
        s.all()
        assertEquals(1, s.trouble().suspect.size)
        assertTrue(file.exists())
        assertFalse(File(root, "aside").exists())
        // The next read moves it.
        assertTrue(holds(s, block(other, v2, 2)))
        assertFalse(file.exists())
        assertEquals(1, File(root, "aside").listFiles()!!.size)
        assertTrue(s.trouble().aside.single().contains("checksum"))
        assertEquals(emptyList(), s.trouble().suspect)
        // Still so after another start, and a new one takes its place.
        val again = store()
        assertEquals(1, again.trouble().aside.size)
        assertTrue(missing(again))
        again.commit(block(key, v1, 3))
        assertFalse(missing(again))
        // Found by a read of its own: unreadable, and aside at once.
        s.close()
        val h = again.copies(other).single()
        flip(File(root, h.id), 64 + 5 * 40)
        again.close()
        assertEquals(TileAnswer.Unreadable, again.tile(h, 11, 332, 722))
        assertEquals(emptyList(), again.copies(other))
        assertEquals(TileAnswer.NotHere, again.tile(h, 11, 332, 722))
        assertEquals(2, File(root, "aside").listFiles()!!.size)
    }

    @Test
    fun aFileThatIsNotWhatItsNameSaysIsNotServed() {
        val s = store()
        val id = s.commit(block(map, v1, 1)).id
        val one = BlockKey(BlockLayer.MAP, 11, 1, 1)
        val good = File(root, s.commit(block(one, v1, 2)).id)
        s.close()
        good.copyTo(File(root, id), overwrite = true)
        // And a file in another delivery's folder.
        val moved = File(root, "osm/${v2.id}/${good.name}")
        good.copyTo(moved)
        val again = store()
        assertEquals("v1", again.copies(one).single().meta.version.name)
        assertEquals(TileAnswer.Unreadable, again.tile(again.copies(map).single(), 11, 331, 722))
        assertEquals(emptyList(), again.copies(map))
        assertFalse(moved.exists())
        assertTrue(good.exists())
    }

    @Test
    fun aNewerFormatIsLeftAloneAndReported() {
        val id = store().commit(block(map, v1, 1)).id
        val file = File(root, id)
        val byName = File(file.parentFile, "whatever-a-later-app-writes.dyb2").apply { writeText("later") }
        val foreign = File(file.parentFile, "notes.txt").apply { writeText("?") }
        val before = listOf(byName, foreign).map { it.readBytes().toList() }
        val s = store()
        assertTrue(holds(s, block(map, v1, 1)))
        val t = s.trouble()
        assertEquals(listOf(byName.name), t.newer.map { it.substringAfterLast('/') })
        assertEquals(1, t.foreign)
        assertEquals(emptyList(), t.aside)
        assertEquals(before, listOf(byName, foreign).map { it.readBytes().toList() })
    }

    /** A later version says so in the name as well, so one flipped version byte is damage, not a newer file for good. */
    @Test
    fun aFlippedVersionByteIsDamage() {
        val file = File(root, store().commit(block(map, v1, 1)).id)
        flip(file, 7)
        val s = store()
        assertEquals(emptyList(), s.copies(map))
        assertEquals(emptyList(), s.trouble().newer)
        s.commit(block(map, v1, 1))
        assertEquals(1, s.trouble().aside.size)
        assertTrue(holds(s, block(map, v1, 1)))
    }

    /** [file] as a later version might have written it: a flag this one does not know on its first tile. */
    private fun later(file: File) = file.writeBytes(file.readBytes().also { b ->
        fun u32(at: Int) = (0 until 4).fold(0) { v, i -> (v shl 8) or (b[at + i].toInt() and 0xFF) }
        b[64 + 17] = 2
        val crc = java.util.zip.CRC32C().apply { update(b, 0, 60); update(b, 64, u32(40) * 40 + u32(44)) }.value
        for (i in 0 until 4) b[60 + i] = (crc ushr (24 - 8 * i)).toByte()
    })

    @Test
    fun whatALaterAppWroteIsServedAndNeverRewritten() {
        val c = block(map, v1, 1)
        val held = store().commit(c)
        val part = store().stage(BlockContent(map, v1, 10, c.tiles.filterKeys { it < 30 }))
        for (h in listOf(held, part)) later(File(root, h.id))
        val s = store()
        val h = s.copies(map).single()
        assertContentEquals(c.tiles[0]!!.bytes, s.tile(h, 11, 331, 722).here().bytes)
        assertNull(s.cut(h, 12))
        assertEquals(14, s.copies(map).single().copy.depth)
        // The next stop's tiles go beside it.
        s.stage(BlockContent(map, v1, 5, c.tiles.filterKeys { it >= 30 }))
        assertEquals(listOf(55, 30), s.staged(map).map { s.content(it)!!.tiles.size })
        assertEquals(emptyList(), s.trouble().aside)
    }

    @Test
    fun aClockMovedBackCannotMakeOldDataWin() {
        val s = store()
        val first = s.commit(block(map, v1, 1, at = 1_000))
        val second = s.commit(block(map, v1, 2, at = 5))
        assertEquals(1_001, second.fetchedAtMs)
        assertEquals(second.id, BlockPick.pick(s.copies(map).map { it.copy }, 14)!!.copy.id)
        assertTrue(File(root, first.id).exists())
        assertEquals(5, s.commit(block(map, v2, 3, at = 5)).fetchedAtMs) // another version's has its own
        assertEquals(1_001, store().copies(map).first { it.id == second.id }.fetchedAtMs)
        assertTrue(holds(store(), block(map, v1, 2)))
    }

    /** T573a: fetched while the clock was a year ahead: it would win every pick, and hand its date on to all that come after it. */
    @Test
    fun aNewFileDoesNotTakeADateAhead() {
        val day = 24L * 3600 * 1000
        val now = BlockClock.WRITTEN_MS + 30 * day
        fun at(ms: Long) = BlockStore(root, 4, syncFolder = {}, clock = { BlockClock(ms, BlockClock.WRITTEN_MS) }).also { stores += it }
        val first = at(now + 365 * day).commit(block(map, v1, 1, at = now + 365 * day))
        assertEquals(now + 365 * day, first.fetchedAtMs)
        val s = at(now)
        assertEquals(0L, s.copies(map).single().copy.fetchedAtMs, "no date, once the clock is right")
        val second = s.commit(block(map, v1, 2, at = now))
        assertEquals(now, second.fetchedAtMs)
        assertEquals(second.id, BlockPick.pick(s.copies(map).map { it.copy }, 14)!!.copy.id)
        assertEquals(listOf(second.id, first.id), s.files(map).map { it.id }, "the reader asks the new one first")
        // A clock back in 1970 says nothing of any date.
        assertEquals(now, at(5).copies(map).first { it.id == second.id }.copy.fetchedAtMs)
        assertEquals(now + 1, at(now).commit(block(map, v1, 3, at = 5)).fetchedAtMs)
    }

    /** T573a: the older file that a kill, or a folder that could not be synced, kept from going. */
    @Test
    fun twoCopiesAfterAKillBecomeOne() {
        val z9 = BlockKey(BlockLayer.MAP, 9, 82, 180)
        val other = BlockKey(BlockLayer.MAP, 11, 332, 722)
        val lacking = BlockKey(BlockLayer.MAP, 11, 333, 722)
        val file = BlockKey(BlockLayer.MAP, 11, 334, 722)
        val aside = BlockKey(BlockLayer.MAP, 11, 335, 722)
        store().run {
            for (k in listOf(map, z9)) { commit(block(k, v1, 1)); commit(block(k, v2, 2, at = 20)) }
            commit(block(other, v1, 1))
            // The newer one has less: both stay.
            commit(block(lacking, v1, 1)); commit(block(lacking, v2, 2, at = 20, depth = 13))
            // Two sources, or a file's: none is the other's double.
            commit(block(file, v1, 1)); commit(block(file, BlockMeta.of("server", BlockVersion("v1", 1_000), BlockOrigin.FILE, "a"), 1, at = 20))
            // What a stop kept aside is in the saved file, byte for byte.
            stage(BlockContent(aside, v1, 30, tiles(aside, 1).filterKeys { it < 9 })); commit(block(aside, v1, 1, at = 20))
        }
        val s = store()
        s.warm()
        assertEquals(listOf("v2"), s.copies(map).map { it.meta.version.name })
        assertEquals(listOf("v2"), s.copies(z9).map { it.meta.version.name })
        assertTrue(holds(s, block(map, v2, 2)))
        assertEquals(listOf(1, 2, 2), listOf(other, lacking, file).map { s.copies(it).size })
        assertEquals(emptyList(), s.staged(aside))
        assertEquals(1, s.copies(aside).size)
        // While the folder cannot be synced nothing goes, and one that does not read back frees nothing.
        for (bad in listOf("sync", "bytes")) {
            val at = File(dir, "bad-$bad")
            store(at).run { commit(block(map, v1, 1)); commit(block(map, v2, 2, at = 20)) }
            if (bad == "bytes") named(at, v2).let { f -> flip(f, f.length().toInt() - 1) }
            val t = store(at, sync = { if (bad == "sync") throw IOException("no") })
            t.warm()
            assertTrue(holds(t, block(map, v1, 1)), bad)
        }
    }

    /** T573a: T572b's mover, killed after it saved the block and before the staged file that it was made from went. */
    @Test
    fun aStagedFileGoesWhereTheSavedOneHasItsTiles() {
        val lacks = BlockKey(BlockLayer.MAP, 11, 332, 722)
        val differs = BlockKey(BlockLayer.MAP, 11, 333, 722)
        val version = BlockKey(BlockLayer.MAP, 11, 334, 722)
        val older = BlockKey(BlockLayer.MAP, 11, 335, 722)
        store().run {
            for (k in listOf(map, lacks, differs, version, older)) stage(BlockContent(k, v1, 10, tiles(k, 1).filterKeys { it in 2..9 }))
            commit(block(map, v1, 1, at = 20))
            commit(BlockContent(lacks, v1, 20, tiles(lacks, 1).filterKeys { it != 9 }))
            commit(block(differs, v1, 2, at = 20))
            // Of an older version, whose tiles may differ: it goes as an older saved file does, where the newer has every one.
            commit(BlockContent(version, v2, 20, tiles(version, 2).filterKeys { it != 9 }))
            commit(block(older, v2, 2, at = 20))
            assertEquals(1, staged(map).size, "the kill")
        }
        val s = store()
        s.warm()
        assertEquals(listOf(0, 1, 1, 1, 0), listOf(map, lacks, differs, version, older).map { s.staged(it).size })
        assertTrue(holds(s, block(map, v1, 1)))
    }

    /** T573a: a writer frees what it replaces itself, once it knows that it may. */
    @Test
    fun aBlockBeingWrittenIsNotCleared() {
        store().commit(block(map, v1, 1))
        var works = false
        val s = store(sync = { if (!works) throw IOException("no") })
        val old = s.copies(map).single()
        s.commit(block(map, v2, 2, at = 20), listOf(old.id))
        works = true
        s.warm()
        assertEquals(2, s.copies(map).size)
        s.warm()
        assertEquals(2, s.copies(map).size)
        val next = store()
        next.warm()
        assertEquals(listOf("v2"), next.copies(map).map { it.meta.version.name })
    }

    /** T573a: the disk refuses a file: that is asked once, not for every tile of every block. */
    @Test
    fun aFileThatFailsIsOpenedOncePerReload() {
        val c = block(map, v1, 1)
        store().commit(c)
        // A folder under a block's name: there, and no open of it succeeds.
        val bad = File(root, "osm/${BlockMeta.of("server", BlockVersion("v0")).id}/11-331-722_14_2_10.dyb1").also { it.mkdirs() }
        val s = store()
        val h = s.copies(map).single()
        repeat(20) { i -> assertContentEquals(c.tiles[0]!!.bytes, s.tile(h, 11, 331, 722).here().bytes, "$i") }
        assertEquals(2, s.trouble().readErrors, "when it was listed, and once more")
        assertEquals(1, s.trouble().suspect.size)
        bad.delete()
        s.reload()
        assertEquals(emptyList(), s.trouble().suspect)
    }

    @Test
    fun oneStoreAFolderAndASecondDeletesNoWriteUnderWay() {
        assertTrue(BlockStore.of(root) === BlockStore.of(File(root, "../blocks")))
        val left = File(root, "osm/${v1.id}/11-1-1_14_2_10.dyb1.0.tmp").apply { parentFile!!.mkdirs(); writeText("stopped") }
        val s = store(rename = { from, to ->
            store().all() // another store lists the folder in the middle of the write
            assertTrue(from.exists())
            ReplaceFile.atomicRename(from, to)
        })
        s.commit(block(map, v1, 1))
        assertFalse(left.exists())
        assertTrue(holds(store(), block(map, v1, 1)))
    }

    /** Commits, deletes and reads of a few blocks at once: a read is a whole tile of some version or nothing, and what was committed last is held. */
    @Test
    fun commitsAndDeletesDuringReads() {
        val keys = List(3) { BlockKey(BlockLayer.MAP, 11, 300 + it, 700) }
        // Seed n's first tile says n.
        fun of(k: BlockKey, n: Int) = BlockContent(k, v1, 10, mapOf(0 to BlockTile(ByteArray(300) { n.toByte() }, MapSchema.OUTDOORS)))
        val s = store(maxOpen = 2)
        val pool = Executors.newFixedThreadPool(7)
        val wrong = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val writing = java.util.concurrent.atomic.AtomicInteger(3)
        for (k in keys) pool.execute {
            try {
                for (n in 1..60) {
                    val before = s.copies(k).map { it.id }
                    val h = s.commit(of(k, n))
                    // Twice at once, by name: only the files that were there go.
                    s.delete(before)
                    s.delete(before)
                    if (s.copies(k).none { it.id == h.id }) wrong += "$k: $n is gone"
                }
            } catch (e: Throwable) {
                wrong += "$k: $e"
            } finally {
                writing.decrementAndGet()
            }
        }
        repeat(4) {
            pool.execute {
                while (writing.get() > 0) for (k in keys) for (h in s.copies(k)) when (val t = s.tile(h, 11, k.x, k.y)) {
                    is TileAnswer.Here -> t.tile.bytes!!.let { b -> if (b.size != 300 || b.any { it != b[0] }) wrong += "torn" }
                    TileAnswer.NotHere -> Unit // deleted since it was listed
                    TileAnswer.Unreadable -> wrong += "unreadable"
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(120, TimeUnit.SECONDS))
        assertEquals(emptyList(), wrong.toList())
        for (k in keys) assertEquals(60, s.copies(k).maxBy { it.fetchedAtMs }.let { s.tile(it, 11, k.x, k.y).here().bytes!![0] })
        assertEquals(emptyList(), s.trouble().aside)
    }

    @Test
    fun aStopKeepsItsTilesAndTheNextRunStartsFromThem() {
        val all = tiles(map, 1)
        val s = store()
        s.stage(BlockContent(map, v1, 10, all.filterKeys { it < 30 }))
        s.stage(BlockContent(map, v1, 11, all.filterKeys { it in 25 until 60 }))
        s.stage(BlockContent(map, v2, 12, mapOf(70 to BlockTile(ByteArray(3)))))
        val again = store()
        assertEquals(emptyList(), again.copies(map)) // not held, so still wanted
        val left = again.staged(map)
        assertEquals(listOf("v2", "v1"), left.map { it.meta.version.name })
        val kept = again.content(left[1])!!.tiles
        assertEquals((0 until 60).toSet(), kept.keys)
        for ((i, t) in kept) assertContentEquals(all[i]!!.bytes, t.bytes)
        assertEquals(13, left[1].copy.depth) // z13 whole, z14 in part
        BlockTiles.forEach(map) { z, x, y -> if (BlockTiles.index(map, z, x, y) == 59) assertContentEquals(all[59]!!.bytes, again.tile(left[1], z, x, y).here().bytes) }
        // Completed: the staged files go with the commit.
        again.commit(BlockContent(map, v1, 20, kept + all.filterKeys { it >= 60 }), left.map { it.id })
        assertEquals(emptyList(), again.staged(map))
        assertTrue(holds(store(), block(map, v1, 1)))
        assertEquals(1, store().all().size)
    }

    @Test
    fun lessDetailRewritesTheBlockAndADeleteIsTheFiles() {
        val s = store()
        val h = s.commit(block(map, v1, 1))
        val cut = s.cut(h, 13)!!
        assertEquals(13, cut.copy.depth)
        assertEquals(listOf(cut.id), s.copies(map).map { it.id })
        assertTrue(cut.bytes < h.bytes / 3)
        assertEquals(tiles(map, 1).filterKeys { it < 21 }.mapValues { it.value.bytes!!.toList() }, s.content(cut)!!.tiles.mapValues { it.value.bytes!!.toList() })
        assertFalse(s.delete(h.id))
        assertFalse(s.delete("osm/nothing/11-1-1_14_2_10.dyb1"))
        assertTrue(s.delete(cut.id))
        assertEquals(emptyList(), s.all())
        assertEquals(emptyList(), store().all())
    }

    // ---- T572a: who hears of a change, and when what a file was made from may go ----

    /** What [s] tells from now on, as `copy came gone rewritten`. */
    private fun told(s: BlockStore) = ArrayList<String>().also { out ->
        s.onChange = { c ->
            // Under no lock of the store: another thread can ask it meanwhile.
            Thread { s.all() }.run { start(); join(10_000); assertFalse(isAlive) }
            out += "${c.copy} +${c.came.count} -${c.gone.count}" + if (c.rewritten) " rewritten" else ""
        }
    }

    @Test
    fun aChangeTellsOfTheTilesThatNoFileHoldsAnyMore() {
        val all = tiles(map, 1)
        store().run { stage(BlockContent(map, v1, 10, all.filterKeys { it < 30 })); commit(block(map, v2, 2)) }
        val s = store()
        val told = told(s)
        assertEquals(2, s.all().size)
        assertEquals(emptyList<String>(), told, "the first listing is no change")
        s.stage(BlockContent(map, v1, 11, all.filterKeys { it in 25 until 60 }))
        assertEquals(listOf("server@v1 +30 -0"), told, "once, with the older file it was joined to gone")
        told.clear()
        val whole = s.commit(BlockContent(map, v1, 20, all), s.staged(map).map { it.id })
        assertEquals(listOf("server@v1 +25 -0"), told, "the same tiles in another file")
        told.clear()
        val cut = s.cut(whole, 13)!!
        assertEquals(listOf("server@v1 +0 -64"), told)
        told.clear()
        s.commit(block(map, v1, 5), listOf(cut.id))
        assertEquals(listOf("server@v1 +64 -0 rewritten"), told, "other bytes under the same name")
        told.clear()
        s.delete(s.copies(map).map { it.id })
        assertEquals(setOf("server@v1 +0 -85", "server@v2 +0 -85"), told.toSet())
        // A trunk file is an archive's, not an area's.
        told.clear()
        s.delete(s.writeTrunk(BlockLayer.MAP, v1, 10) { it.add(9, 82, 180, BlockTile(ByteArray(9))) }.id)
        assertEquals(emptyList<String>(), told)
    }

    /** Who picks a copy hears of the new file while those it replaces are still there: a pick made before is asked anew. */
    @Test
    fun aPlacedFileIsToldOfBeforeWhatItReplacesGoes() {
        val s = store()
        val old = s.commit(block(map, v1, 1))
        val there = ArrayList<List<String>>()
        s.onPlaced = { k -> there += s.files(k).mapNotNull { it.meta.version.name }.sorted() }
        val was = s.changes
        s.commit(block(map, v2, 2), listOf(old.id))
        assertEquals(listOf(listOf("v1", "v2")), there.toList())
        assertTrue(s.changes > was)
        assertEquals(1, s.files(map).size)
    }

    @Test
    fun aDamagedFileAndADamagedTileAreToldOfOnce() {
        val held = store().commit(block(map, v1, 1))
        val file = File(root, held.id)
        val good = file.readBytes()
        file.writeBytes(good.copyOf().also { it[it.size - 1]++ }) // in the last tile's bytes
        val s = store()
        val told = told(s)
        repeat(2) { BlockTiles.forEach(map) { z, x, y -> s.copies(map).forEach { h -> s.tile(h, z, x, y) } } }
        assertEquals(listOf("server@v1 +0 -1"), told)
        assertEquals(84, s.tilesOf(s.files(map).single()).count)
        told.clear()
        s.close()
        file.writeBytes(good.copyOf().also { it[70]++ }) // its head
        s.tile(s.files(map).single(), 11, 331, 722)
        assertEquals(1, told.size)
        assertEquals(emptyList(), s.files(map))
    }

    @Test
    fun whatAStagedFileHoldsIsAskedOfTheFileOnce() {
        val all = tiles(map, 1)
        store().run { stage(BlockContent(map, v1, 10, all.filterKeys { it in 3 until 30 })); commit(block(map, v2, 2)) }
        val s = store()
        assertEquals(listOf(false, true), s.files(map).map { it.staged }, "the block first")
        assertEquals(0, s.openFiles)
        val left = s.files(map).last()
        assertEquals((3 until 30).toSet(), (0 until 85).filter { s.tilesOf(left).has(it) }.toSet())
        s.close()
        assertEquals(27, s.tilesOf(left).count)
        assertEquals(85, s.tilesOf(s.files(map).first()).count)
        assertEquals(0, s.openFiles, "neither was opened again")
        assertEquals(200L, s.info(left, 12, 662, 1445)?.bytes)
        assertNull(s.info(left, 11, 331, 722), "not in it")
        assertEquals(s.all().filter { it.staged }.sumOf { it.bytes } to s.all().filter { !it.staged }.sumOf { it.bytes }, s.bytes.let { it.staged to it.saved })
        assertFalse(s.isEmpty)
        assertTrue(store(File(dir, "none")).isEmpty)
        store().run { warm(); val before = openFiles; tilesOf(files(map).last()); assertEquals(before, openFiles) }
    }

    @Test
    fun whatABlockWasMadeFromGoesOnlyOnceTheFolderIsOnTheDisk() {
        val old = store().commit(block(map, v1, 1))
        var works = false
        val s = store(sync = { if (!works) throw IOException("no") })
        var asked = 0
        val safe: (BlockStore.Held) -> Boolean = { h ->
            asked++
            assertEquals(setOf(old.id, h.id), s.copies(map).map { it.id }.toSet(), "asked before anything goes")
            true
        }
        val second = s.commit(block(map, v2, 2), listOf(old.id), safe)
        assertEquals(0, asked)
        assertEquals(setOf(old.id, second.id), s.copies(map).map { it.id }.toSet())
        s.delete(second.id)
        works = true
        val third = s.commit(block(map, v2, 2), listOf(old.id), safe)
        assertEquals(1, asked)
        assertEquals(listOf(third.id), s.copies(map).map { it.id })
        // Refused: a commit keeps what it would replace, a cut takes itself back.
        val fourth = s.commit(block(map, v2, 3), listOf(third.id)) { false }
        assertEquals(setOf(third.id, fourth.id), s.copies(map).map { it.id }.toSet())
        assertNull(s.cut(fourth, 12) { false })
        assertEquals(setOf(third.id, fourth.id), s.copies(map).map { it.id }.toSet())
    }

    /** `BlockPlan`'s commit and the store together: the copy that lost goes after the new one is in. */
    @Test
    fun thePlansCommitActsOnTheStore() {
        val s = store()
        val old = s.commit(block(key, v1, 1))
        val new = block(key, v2, 2, at = 20)
        val arrived = old.copy.copy(id = "arrived", version = v2.version, fetchedAtMs = 20)
        val act = BlockPlan(wanted, 1, 100, { k -> s.copies(k).map { it.copy } }, { null }).commit(key, arrived)
        val held = s.commit(new, (act as CommitAct.Commit).frees.map { it.id })
        assertEquals(listOf(held.id), s.copies(key).map { it.id })
        assertEquals("v2", held.meta.version.name)
    }

    @Test
    fun aTrunkFileIsPickedPerTileAndGoesWhole() {
        val file = BlockMeta.of("sha256-1", origin = BlockOrigin.FILE, owner = "area-1")
        val header = ByteArray(127) { it.toByte() }
        val s = store()
        val whole = s.writeTrunk(BlockLayer.ELEVATION, file, 10, 5, header, "{}".toByteArray()) { w ->
            w.add(0, 0, 0, BlockTile(ByteArray(9)))
            w.add(9, 82, 180, BlockTile(ByteArray(20)))
            w.add(9, 83, 180, BlockTile(ByteArray(20), clipped = true))
            w.add(16, 10608, 23112, BlockTile(ByteArray(30)))
        }
        for (st in listOf(s, store())) {
            val c = st.copies(BlockKey(BlockLayer.ELEVATION, 9, 82, 180)).single()
            assertEquals(listOf<Any?>(9, 5, BlockOrigin.FILE, "area-1"), listOf(c.copy.depth, c.copy.rank, c.copy.origin, c.copy.owner))
            assertEquals(20, st.tile(c, 9, 82, 180).here().bytes!!.size)
            assertFalse(st.delete(c.id)) // one tile of many
            assertNull(st.copies(BlockKey(BlockLayer.ELEVATION, 9, 83, 180)).single().copy.depth) // clipped: drawn, complete to nothing
            assertEquals(emptyList(), st.copies(BlockKey(BlockLayer.ELEVATION, 9, 84, 180)))
            assertEquals(emptyList(), st.copies(BlockKey(BlockLayer.MAP, 9, 82, 180)))
            val f = st.all().single()
            assertTrue(f.isTrunkFile)
            assertEquals(30, st.tile(f, 16, 10608, 23112).here().bytes!!.size)
            assertTrue(st.tile(f, 9, 83, 180).here().clipped)
            assertContentEquals(header, st.trunkFile(f) { it.archiveHeader })
        }
        // A stopped one leaves nothing.
        assertFailsWith<IllegalStateException> { s.writeTrunk(BlockLayer.MAP, file, 10) { error("stopped") } }
        assertEquals(1, root.walk().count { it.isFile })
        stores.forEach { it.close() }
        // A damaged page of the index: its tiles cannot be read, and the file stays. With one page that is all of them.
        val f = File(root, whole.id)
        val sound = f.readBytes()
        flip(f, sound.size - 100)
        val t = store()
        val c = t.copies(BlockKey(BlockLayer.ELEVATION, 9, 82, 180)).single()
        assertNull(c.copy.depth)
        assertEquals(TileAnswer.Unreadable, t.tile(c, 9, 82, 180))
        assertTrue(f.exists())
        // A damaged head: only asked, it stays where it is; a read moves it.
        t.close()
        f.writeBytes(sound.also { it[30]++ })
        val u = store()
        assertEquals(emptyList(), u.copies(BlockKey(BlockLayer.ELEVATION, 9, 82, 180)))
        assertTrue(f.exists())
        val again = u.writeTrunk(BlockLayer.ELEVATION, file, 20) { }
        assertFalse(f.exists())
        assertEquals(1, u.trouble().aside.size)
        assertTrue(u.delete(again.id))
    }

    @Test
    fun theOpenFilesAreBoundedWhileManyThreadsRead() {
        val keys = List(12) { BlockKey(BlockLayer.MAP, 11, 300 + it, 700) }
        store().run { keys.forEachIndexed { i, k -> commit(block(k, v1, i, depth = 12)) } }
        val s = store(maxOpen = 3)
        val pool = Executors.newFixedThreadPool(6)
        val wrong = java.util.concurrent.atomic.AtomicInteger()
        repeat(6) { t ->
            pool.execute {
                val r = Random(t)
                repeat(300) {
                    val i = r.nextInt(keys.size)
                    val k = keys[i]
                    val ok = (s.tile(s.copies(k).single(), 11, k.x, k.y) as? TileAnswer.Here)?.tile?.bytes.contentEquals(tiles(k, i, 12)[0]!!.bytes)
                    if (!ok || s.openFiles > 3) wrong.incrementAndGet()
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        assertEquals(0, wrong.get())
        assertEquals(0, s.trouble().readErrors)
        // An interrupted reader closes the channel under it: nothing is set aside, and the next read is served.
        Thread.currentThread().interrupt()
        s.tile(s.copies(keys[0]).single(), 11, keys[0].x, keys[0].y)
        Thread.interrupted()
        assertNotNull(s.tile(s.copies(keys[0]).single(), 11, keys[0].x, keys[0].y).here().bytes)
        assertEquals(emptyList(), s.trouble().aside)
    }

    /** T612: what a cold start's report reads: the listing's begin and end, and who waited for it. */
    @Test
    fun aQuestionBeforeTheListingIsNotedWithItsWaitAndNoneAfter() {
        store().commit(block(map, v1, 1))
        val s = store()
        assertEquals(listOf<Any>(0L, 0L, 0), listOf<Any>(s.listingFrom, s.listingTo, s.waits.size))
        assertFalse(s.isEmpty) // makes the listing itself
        assertTrue(s.listingFrom != 0L && s.listingTo >= s.listingFrom)
        val w = s.waits.single()
        assertEquals(Thread.currentThread().name, w.thread)
        assertTrue(w.from <= s.listingFrom && w.from + w.ns >= s.listingTo)
        s.files(map)
        s.isEmpty
        assertEquals(1, s.waits.size)
    }
}
