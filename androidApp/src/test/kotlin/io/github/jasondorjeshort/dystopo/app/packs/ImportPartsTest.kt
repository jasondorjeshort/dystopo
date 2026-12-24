package io.github.jasondorjeshort.dystopo.app.packs

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** T593: what an import killed with its process leaves goes at the next start; a running import's files stay. */
class ImportPartsTest {
    private val dir: File = Files.createTempDirectory("importparts").toFile()

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun theLeftPartsGoAndARunningImportsStay() {
        val before = ImportParts(dir)
        before.next(0).writeText("terrain")
        before.next(1).writeText("map")
        val others = listOf("rainier-dem.pmtiles", "rainier-dem.pmtiles.part", ".catalog.json") // a download's part is its own to resume
        for (n in others) File(dir, n).writeText("x")
        assertEquals(0, before.clearLeft(), "an import of this process is not left over")
        val after = ImportParts(dir) // the next start
        val running = after.next(0).apply { writeText("new") } // begun before the clearing ran
        assertEquals(2, after.clearLeft())
        assertEquals((others + running.name).toSet(), dir.list()!!.toSet())
        assertEquals("new", running.readText())
        assertEquals(0, after.clearLeft())
    }
}
