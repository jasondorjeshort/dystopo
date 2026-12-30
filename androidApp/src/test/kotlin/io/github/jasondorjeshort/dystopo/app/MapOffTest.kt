package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.areas.AreaFiles
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.firstrun.WorldOverview
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T342, T589, T590: older apps had a switch that turned a map off ([Areas.Record.off], or for a map no record names the list
 * [PackSet.OFF_FILE] beside the primary). This one has none and opens every map; what is stored is still read and kept.
 */
class MapOffTest {
    private val assets = File(System.getProperty("dystopo.mapAssets") ?: "build/generated/mapAssets")
    private val bundled = File(assets, WorldOverview.ASSET)
    private val box = AreaOfInterest(AreaShape.Box(-121.95, 46.68, -121.45, 46.98), 8, 14, "Rainier")

    private fun tmpDir(): File = Files.createTempDirectory("map-off").toFile().apply { deleteOnExit() }

    /** A root with two vector-only maps `wide` and `fine` (copies of the bundled overview: any archive that opens will do). */
    private fun rootWithTwoMaps(): File {
        val root = tmpDir()
        val packs = File(root, PackSet.PACKS_DIR).apply { mkdirs() }
        for (n in listOf("wide", "fine")) bundled.copyTo(File(packs, "$n-outdoors.pmtiles"))
        return root
    }

    private fun writeRecords(root: File, vararg records: Areas.Record) {
        val dir = File(root, Areas.DIR).apply { mkdirs() }
        val files = AreaFiles(records.toList())
        File(dir, "areas.json").writeText(files.mainText())
        files.siblingText()?.let { File(dir, "areas2.json").writeText(it) }
    }

    private fun names(p: PackSet) = p.regions.map { it.name }.sorted()

    @Test
    fun theListOfAnOlderAppIsReadAndGoesWhenItIsEmpty() {
        val roots = listOf(rootWithTwoMaps())
        assertEquals(emptySet(), PackSet.storedOff(roots))
        PackSet.storeOff(roots, "fine", true)
        PackSet.storeOff(roots, "wide", true)
        assertEquals(setOf("fine", "wide"), PackSet.storedOff(roots))
        PackSet.storeOff(roots, "fine", false)
        assertEquals(setOf("wide"), PackSet.storedOff(roots))
        PackSet.storeOff(roots, "wide", false)
        assertFalse(File(roots[0], "${PackSet.PACKS_DIR}/${PackSet.OFF_FILE}").exists(), "the empty list goes")
    }

    @Test
    fun aRecordWithoutTheFieldReadsOnAndTheFieldIsWrittenOnlyWhenSet() {
        val r = Areas.Record(id = "a0002", name = "Rainier", area = box, createdAt = 1, state = "done", pack = "wide")
        assertFalse("off" in r.json())
        assertFalse(Areas.Record.parse(r.json()).off)
        val off = r.copy(off = true)
        assertEquals(true, off.json()["off"])
        assertTrue(Areas.Record.parse(MiniJson.parseObject(MiniJson.encode(off.json()))).off)
    }

    /** Whichever way it was off, and as the primary one too. */
    @Test
    fun aMapAnOlderAppSwitchedOffIsUsedAgain() {
        val root = rootWithTwoMaps()
        val roots = listOf(root)
        writeRecords(root, Areas.Record(id = "a0003", name = "Rainier wide", area = box, createdAt = 1, state = "done", pack = "wide", off = true))
        PackSet.storeActive(roots, "fine")
        PackSet.storeOff(roots, "fine", true)
        PackSet.open(roots).let { p ->
            try {
                assertEquals(listOf("fine", "wide"), names(p))
                assertEquals(setOf("fine", "wide"), p.osmPacks.mapNotNull { p.packOf(it) }.toSet(), "every reader of the set sees them")
            } finally { p.close() }
        }
        assertEquals(setOf("fine"), PackSet.storedOff(roots), "what the older app wrote stays")
        assertEquals("fine", PackSet.storedActive(roots))
    }
}
