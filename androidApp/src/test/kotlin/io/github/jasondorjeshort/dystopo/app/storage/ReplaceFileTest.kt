package io.github.jasondorjeshort.dystopo.app.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T592: [ReplaceFile] with its rename failing, and with the process stopped before and after each rename and delete. */
class ReplaceFileTest {
    private val dir: File = Files.createTempDirectory("replace-file").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private class Killed : RuntimeException("killed")

    private fun file(name: String, text: String) = File(dir, name).apply { parentFile.mkdirs(); writeText(text) }
    private val refuse: (File, File) -> Unit = { _, _ -> throw IOException("refused") }

    @Test
    fun aFileTakesThePlaceOfTheOldOneOrOfNone() {
        val target = file("a-dem.pmtiles", "old")
        val part = file("a.part", "new")
        ReplaceFile.replace(part, target)
        assertEquals("new", target.readText())
        assertFalse(part.exists())
        val fresh = File(dir, "b-dem.pmtiles")
        ReplaceFile.replace(file("b.part", "first"), fresh)
        assertEquals("first", fresh.readText())
    }

    @Test
    fun aFailedRenameLeavesTheOldFileAndSaysSo() {
        val target = file("a-dem.pmtiles", "old")
        val part = file("a.part", "new")
        val e = assertFailsWith<IOException> { ReplaceFile.replace(part, target, refuse) }
        assertEquals("a-dem.pmtiles could not be saved; the old file is kept", e.message)
        assertEquals("refused", e.cause?.message)
        assertEquals("old", target.readText())
        assertEquals("new", part.readText())
        assertFailsWith<IOException> { ReplaceFile.replace(File(dir, "missing.part"), target) }
        assertEquals("old", target.readText())
        assertEquals("b.json could not be saved", assertFailsWith<IOException> { ReplaceFile.write(File(dir, "b.json"), "x", refuse) }.message)
    }

    @Test
    fun aTextIsTheOldOneOrTheNewOneWhole() {
        val f = file("areas.json", "old")
        assertFailsWith<IOException> { ReplaceFile.write(f, "new", refuse) }
        assertEquals("old", f.readText())
        assertFailsWith<Killed> { ReplaceFile.write(f, "new") { _, _ -> throw Killed() } }
        assertEquals("old", f.readText())
        ReplaceFile.write(f, "newer") // over the temporary file the stop left
        assertEquals("newer", f.readText())
        assertEquals(listOf("areas.json"), dir.list()!!.toList())
    }

    /** A map of two files replaced, the old map file under another name: stopped, or a rename refused, at every point. */
    @Test
    fun stoppedBetweenAnyTwoStepsEachRoleHasAReadableFile() {
        var stops = 0
        for (fail in listOf(false, true)) for (at in 0..STEPS) {
            dir.listFiles()!!.forEach { it.deleteRecursively() }
            val dem = file("a-dem.pmtiles", "old dem")
            val oldMap = file("a-osm.pmtiles", "old map")
            val map = File(dir, "a-outdoors.pmtiles")
            val swaps = listOf(ReplaceFile.Swap(file("0.part", "new dem"), dem), ReplaceFile.Swap(file("1.part", "new map"), map, oldMap))
            var n = 0
            fun point() { if (n++ == at) { stops++; throw if (fail) IOException("refused") else Killed() } }
            val rename = { a: File, b: File -> point(); ReplaceFile.atomicRename(a, b); if (!fail) point() }
            val delete = { f: File -> if (!fail) point(); f.delete().also { if (!fail) point() } }
            val done = runCatching { ReplaceFile.replaceAll(swaps, rename, delete) }
            val where = "fail=$fail at $at"
            assertTrue(dem.readText() in listOf("old dem", "new dem"), where)
            assertTrue((map.isFile && map.readText() == "new map") || (oldMap.isFile && oldMap.readText() == "old map"), where)
            if (map.isFile) assertEquals("new dem", dem.readText(), "$where: in order")
            if (done.isSuccess) {
                assertEquals(listOf(oldMap), done.getOrThrow(), where)
                assertEquals(setOf("a-dem.pmtiles", "a-outdoors.pmtiles"), dir.list()!!.toSet(), where)
            } else if (fail) {
                assertTrue(oldMap.isFile, "$where: nothing is deleted after a failure")
                assertTrue(done.exceptionOrNull()!!.message!!.endsWith("the old file is kept"), where)
            }
        }
        assertEquals(STEPS + 2, stops, "a stop before and after each rename and the delete; a refusal of each rename")
    }

    private companion object {
        /** Before and after each of two renames and one delete. */
        const val STEPS = 6
    }
}
