package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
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
        BlockTiles.forEach(map) { z, x, y -> assertContentEquals(c.tiles[BlockTiles.index(map, z, x, y)]!!.bytes, s.tile(h, z, x, y)!!.bytes) }
        assertNull(s.tile(h, 14, 0, 0)) // another block's
        assertNull(s.tile(h, 15, 331 shl 4, 722 shl 4)) // a level it does not have
        assertEquals(File(root, h.id).length(), h.bytes)
        assertEquals(emptyList(), s.copies(BlockKey(BlockLayer.MAP, 11, 332, 722)))
        // Trunk tiles are blocks of one.
        val z9 = BlockKey(BlockLayer.MAP, 9, 82, 180)
        s.commit(BlockContent(z9, v1, 10, mapOf(0 to BlockTile.NONE)))
        assertEquals(9, store().copies(z9).single().copy.depth)
        assertNull(store().let { it.tile(it.copies(z9).single(), 9, 82, 180) }!!.bytes)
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
        // A folder that cannot be synced is told, and the block stands.
        val t = store(sync = { throw IOException("no") })
        t.commit(block(map, v2, 2))
        assertTrue(holds(t, block(map, v2, 2)))
        assertEquals(1, t.trouble().folderSyncErrors)
    }

    @Test
    fun aFlippedByteSetsTheBlockAsideAndItIsWantedAgain() {
        val other = BlockKey(BlockLayer.MAP, 11, 332, 722)
        store().run { commit(block(map, v1, 1)); commit(block(other, v1, 2)) }
        val area = AreaOfInterest.around(AreaPoint(46.8529, -121.7604), 1000.0)
        val wanted = Blocks.wanted(listOf(AreaAsk(area, 14, null)))
        fun missing(s: BlockStore, key: BlockKey) = BlockPlan(wanted, 1, 100, { k -> s.copies(k).map { it.copy } }, { null }).met(key).not()
        val key = wanted.walk().map { it.first }.first { !it.isTrunk }
        store().commit(block(key, v1, 3))
        assertFalse(missing(store(), key))
        val file = File(root, store().copies(key).single().id)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) // the last tile's last byte
        val s = store()
        val h = s.copies(key).single()
        val (x, y) = (key.x shl 3) to (key.y shl 3)
        assertNotNull(s.tile(h, 14, x, y)) // the others are sound
        assertNull(s.tile(h, 14, x + 7, y + 7))
        assertEquals(emptyList(), s.copies(key))
        assertTrue(missing(s, key))
        assertNull(s.tile(h, 14, x, y))
        assertTrue(s.trouble().aside.single().contains("checksum"))
        assertFalse(file.exists())
        assertEquals(1, File(root, "aside").listFiles()!!.size)
        // Still so after another start, and a new one takes its place.
        val again = store()
        assertEquals(1, again.trouble().aside.size)
        assertTrue(missing(again, key))
        again.commit(block(key, v1, 3))
        assertFalse(missing(again, key))
        assertTrue(holds(again, block(other, v1, 2)))
    }

    @Test
    fun aFileThatIsNotWhatItsNameSaysIsNotServed() {
        val s = store()
        val id = s.commit(block(map, v1, 1)).id
        s.commit(block(BlockKey(BlockLayer.MAP, 11, 1, 1), v1, 2)).let { File(root, it.id).copyTo(File(root, id), overwrite = true) }
        val again = store()
        val h = again.copies(map).single()
        assertNull(again.tile(h, 11, 331, 722))
        assertEquals(emptyList(), again.copies(map))
        // A file in another delivery's folder.
        val moved = File(root, "osm/${v2.id}/11-1-1_14_2_10.dyb1")
        File(root, "osm/${v1.id}/11-1-1_14_2_10.dyb1").copyTo(moved)
        val third = store()
        assertEquals("v1", third.copies(BlockKey(BlockLayer.MAP, 11, 1, 1)).single().meta.version.name)
        assertFalse(moved.exists())
    }

    @Test
    fun aNewerFormatIsLeftAloneAndReported() {
        val id = store().commit(block(map, v1, 1)).id
        val file = File(root, id)
        val byName = File(file.parentFile, "whatever-a-later-app-writes.dyb2").apply { writeText("later") }
        // One that has a name of today and a later header.
        val header = File(file.parentFile, "11-5-5_14_2_10.dyb1").apply { writeBytes(file.readBytes().also { it[7] = 2 }) }
        val foreign = File(file.parentFile, "notes.txt").apply { writeText("?") }
        val before = listOf(byName, header, foreign).map { it.readBytes().toList() }
        val s = store()
        val key = BlockKey(BlockLayer.MAP, 11, 5, 5)
        s.copies(key).firstOrNull()?.let { assertNull(s.tile(it, 11, 5, 5)) }
        assertEquals(emptyList(), s.copies(key))
        assertTrue(holds(s, block(map, v1, 1)))
        val t = s.trouble()
        assertEquals(setOf(byName.name, header.name), t.newer.map { it.substringAfterLast('/') }.toSet())
        assertEquals(1, t.foreign)
        assertEquals(emptyList(), t.aside)
        assertEquals(before, listOf(byName, header, foreign).map { it.readBytes().toList() })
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
        BlockTiles.forEach(map) { z, x, y -> if (BlockTiles.index(map, z, x, y) == 59) assertContentEquals(all[59]!!.bytes, again.tile(left[1], z, x, y)!!.bytes) }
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

    /** `BlockPlan`'s commit and the store together: the copy that lost goes after the new one is in. */
    @Test
    fun thePlansCommitActsOnTheStore() {
        val s = store()
        val area = AreaOfInterest.around(AreaPoint(46.8529, -121.7604), 1000.0)
        val wanted = Blocks.wanted(listOf(AreaAsk(area, 14, null)))
        val key = wanted.walk().map { it.first }.first { !it.isTrunk }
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
            assertEquals(20, st.tile(c, 9, 82, 180)!!.bytes!!.size)
            assertFalse(st.delete(c.id)) // one tile of many
            assertEquals(emptyList(), st.copies(BlockKey(BlockLayer.ELEVATION, 9, 83, 180))) // clipped: never held
            assertEquals(emptyList(), st.copies(BlockKey(BlockLayer.MAP, 9, 82, 180)))
            val f = st.all().single()
            assertTrue(f.isTrunkFile)
            assertEquals(30, st.tile(f, 16, 10608, 23112)!!.bytes!!.size)
            assertTrue(st.tile(f, 9, 83, 180)!!.clipped)
            assertContentEquals(header, st.trunkFile(f) { it.archiveHeader })
        }
        // A stopped one leaves nothing.
        assertFailsWith<IllegalStateException> { s.writeTrunk(BlockLayer.MAP, file, 10) { error("stopped") } }
        assertEquals(1, root.walk().count { it.isFile })
        s.close()
        val bytes = File(root, whole.id).readBytes()
        File(root, whole.id).writeBytes(bytes.also { it[it.size - 100]++ }) // the index
        val t = store()
        assertEquals(emptyList(), t.copies(BlockKey(BlockLayer.ELEVATION, 9, 82, 180)))
        assertEquals(1, t.trouble().aside.size)
        s.close()
        val again = s.writeTrunk(BlockLayer.ELEVATION, file, 10) { }
        assertTrue(s.delete(again.id))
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
                    val ok = s.tile(s.copies(k).single(), 11, k.x, k.y)?.bytes.contentEquals(tiles(k, i, 12)[0]!!.bytes)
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
        assertNotNull(s.tile(s.copies(keys[0]).single(), 11, keys[0].x, keys[0].y))
        assertEquals(emptyList(), s.trouble().aside)
    }
}
