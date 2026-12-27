package io.github.jasondorjeshort.dystopo.app.launch

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T612: what `POST /debug/launch/plant` plants, and that only that goes again. */
class PlantTest {
    private val dir: File = Files.createTempDirectory("plant").toFile()
    private val store = BlockStore(File(dir, "blocks"))

    @AfterTest
    fun cleanup() {
        store.close()
        dir.deleteRecursively()
    }

    private val meta = { l: BlockLayer -> BlockGather.metaOf("s/${l.route}@v1") }
    private val tile = { l: BlockLayer -> sourceTile(l, byteArrayOf(1, 2, 3), MapSchema.OUTDOORS) }

    @Test fun onlyATestAppIsPlantedIn() {
        assertTrue(Plant.mayPlantIn("io.github.jasondorjeshort.dystopo.debug"))
        assertTrue(Plant.mayPlantIn("io.github.jasondorjeshort.dystopo.measure"))
        assertFalse(Plant.mayPlantIn("io.github.jasondorjeshort.dystopo"))
    }

    @Test fun theAreasLieApartAndAddUpToTheBlocksAsked() {
        for ((blocks, areas) in listOf(5000 to 1, 5000 to 200, 100 to 1, 6000 to 400)) {
            val list = Plant.areas(blocks, areas)
            assertEquals(areas, list.map { it.id }.toSet().size, "$blocks blocks in $areas areas")
            val boxes = list.map { it.bounds }
            for (i in boxes.indices) for (j in 0 until i) assertFalse(
                boxes[i].minLon < boxes[j].maxLon && boxes[j].minLon < boxes[i].maxLon && boxes[i].minLat < boxes[j].maxLat && boxes[j].minLat < boxes[i].maxLat, "$i over $j",
            )
        }
        for (areas in listOf(1, 200)) {
            val n = Blocks.wanted(Plant.areas(5000, areas).map { AreaAsk.of(it) }).walk().count()
            assertTrue(n in 4500..5500, "$n files in $areas areas")
        }
    }

    @Test fun plantedFilesGoAgainAndTheOthersStay() {
        val own = BlockKey(BlockLayer.MAP, 11, 331, 722)
        store.commit(BlockContent(own, meta(BlockLayer.MAP), 10, mapOf(0 to tile(BlockLayer.MAP))))
        val before = Plant.sum(store.all().map { it.id })
        val wanted = linkedMapOf(BlockKey(BlockLayer.MAP, 11, 376, 768) to 14, BlockKey(BlockLayer.MAP, 9, 94, 192) to 9, BlockKey(BlockLayer.ELEVATION, 13, 1504, 3072) to 14)
        val files = Plant.write(store, wanted, 20, meta, tile)
        assertEquals(wanted.values.toList(), files.map { it.copy.depth })
        assertEquals("s/osm@v1", files.first().copyName) // read as the source's own
        // Another start knows them by what they say themselves.
        BlockStore(store.root).use { next ->
            val planted = next.all().filter(Plant::isPlanted)
            assertEquals(3, planted.size)
            assertEquals(before, Plant.sum(next.all().filterNot(Plant::isPlanted).map { it.id }))
            assertEquals(3, next.delete(planted.map { it.id }).size)
            assertEquals(before, Plant.sum(next.all().map { it.id }))
        }
    }

    @Test fun theNoteIsReadBackAndAbsentOrBrokenNamesNothing() {
        val f = File(dir, "note")
        assertNull(PlantNote.read(f))
        val found = mapOf<String, Any?>("files" to "1:0000abcd", "areas" to "0:00000000")
        f.writeText(PlantNote(listOf("a", "b"), found).text())
        val n = PlantNote.read(f)!!
        assertEquals(listOf("a", "b"), n.areas)
        assertEquals(found, n.found)
        f.writeText("{\"areas\":[\"a\"")
        assertEquals(emptyList(), PlantNote.read(f)!!.areas)
    }

    @Test fun theEdgeIsTheOuterCornerOfTheMapsBlocks() {
        val keys = listOf(BlockKey(BlockLayer.MAP, 11, 377, 768), BlockKey(BlockLayer.MAP, 11, 376, 768), BlockKey(BlockLayer.MAP, 11, 375, 769), BlockKey(BlockLayer.MAP, 9, 94, 192), BlockKey(BlockLayer.ELEVATION, 13, 1, 1))
        assertEquals("/osm/14/3008/6144.pbf", Plant.edge(keys)["osm"])
        assertEquals(emptyMap(), Plant.edge(emptyList()))
    }
}
