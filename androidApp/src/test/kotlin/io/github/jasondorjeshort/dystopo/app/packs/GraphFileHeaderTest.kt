package io.github.jasondorjeshort.dystopo.app.packs

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T189: a routing graph's file on the device. */
class GraphFileHeaderTest {
    private val dir: File = Files.createTempDirectory("graph-files").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun graphFilesAreKnownByTheirHeader() {
        val graph = File(dir, "imported.idx").apply { writeBytes(byteArrayOf(0x44, 0x59, 0x53, 0x47, 6, 0, 0, 0, 4)) }
        val archive = File(dir, "x-dem.pmtiles").apply { writeBytes("PMTiles".toByteArray() + ByteArray(120)) }
        assertTrue(PackManager.isGraphFile(graph))
        assertFalse(PackManager.isGraphFile(archive))
        assertFalse(PackManager.isGraphFile(File(dir, "missing")))
    }
}
