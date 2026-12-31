package io.github.jasondorjeshort.dystopo.app.packs

import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.packs.CatalogFile
import io.github.jasondorjeshort.dystopo.packs.CatalogPack
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackRole
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T589: a catalog map that is an area by now is found on the phone, so its row offers no second download of it. */
class CatalogHeldTest {
    private val box = PackBounds(-121.9, 46.7, -121.5, 46.95)
    private val dem = "a".repeat(64)
    private val map = "b".repeat(64)

    private fun pack(name: String, vararg files: Pair<PackRole, String>) = CatalogPack(
        name, name, null, box, 8, 14, null, 2, null, null, emptyList(), "", "h", files.map { (r, sha) -> CatalogFile(r, "f", "/out/f", 1, sha) },
    )

    private fun archive(layer: BlockLayer, copy: String, hash: String) = FileAreas.Archive(layer, copy, copy, hash, 1, 1, "i", 14, "")

    private fun area(id: String, vararg archives: FileAreas.Archive) = FileAreas.Area(id, id, "$id (file)", 1, box, 8, 14, null, archives.toList())

    private val packs = File("packs").absoluteFile

    @Test
    fun anAreaMadeOfThePackIsItAlsoWhenTheServersContentChanged() {
        val a = area("a1", archive(BlockLayer.ELEVATION, File(packs, "rainier-dem.pmtiles").path, dem))
        assertEquals(a, PackCatalogClient.heldAs(pack("rainier", PackRole.DEM to dem), listOf(a)))
        assertEquals(a, PackCatalogClient.heldAs(pack("rainier", PackRole.DEM to "c".repeat(64)), listOf(a)))
        assertNull(PackCatalogClient.heldAs(pack("paradise", PackRole.DEM to "c".repeat(64)), listOf(a)))
    }

    /** The review of T589: another map of the same name could not be fetched. */
    @Test
    fun anotherMapOfTheSameNameIsNotIt() {
        val a = area("a1", archive(BlockLayer.ELEVATION, File(packs, "rainier-dem.pmtiles").path, dem))
        val changed = pack("rainier", PackRole.DEM to "c".repeat(64))
        assertEquals(a, PackCatalogClient.heldAs(changed.copy(bounds = PackBounds(-121.95, 46.7, -121.5, 46.95)), listOf(a)), "built anew a little larger")
        assertEquals(a, PackCatalogClient.heldAs(changed.copy(bounds = null), listOf(a)))
        assertNull(PackCatalogClient.heldAs(changed.copy(bounds = PackBounds(6.7, 45.7, 7.0, 46.0)), listOf(a)), "Mont Blanc")
        assertNull(PackCatalogClient.heldAs(changed.copy(bounds = PackBounds(-121.55, 46.7, -121.0, 46.95)), listOf(a)), "its neighbour")
        val b = area("a2", archive(BlockLayer.ELEVATION, File(packs, "rainier-dem.pmtiles").path, "c".repeat(64)))
        assertEquals(b, PackCatalogClient.heldAs(changed, listOf(a, b)), "of two with the name the one with its content")
    }

    /** T590b: refused before the download, and without the advice to remove a good map. */
    @Test
    fun whileTheFileOfAnotherMapOfTheNameIsThereItIsNotFetched() {
        val held = setOf("rainier")
        assertEquals(
            "the file of another map named 'rainier' is still on this phone; it goes when that map is tidied or removed, then try again",
            PackCatalogClient.placeTaken("rainier", held::contains),
        )
        assertNull(PackCatalogClient.placeTaken("paradise", held::contains))
    }

    @Test
    fun anImportedMapIsItOnlyWithAllOfItsContent() {
        val both = area("a2", archive(BlockLayer.ELEVATION, "dem.pmtiles", dem), archive(BlockLayer.MAP, "map.pmtiles", map))
        val half = area("a3", archive(BlockLayer.ELEVATION, "dem.pmtiles", dem))
        val p = pack("rainier", PackRole.DEM to dem, PackRole.VECTOR to "sha256:$map")
        assertNull(PackCatalogClient.heldAs(p, listOf(half)))
        assertEquals(both, PackCatalogClient.heldAs(p, listOf(half, both)))
        assertNull(PackCatalogClient.heldAs(pack("rainier"), listOf(both)), "a pack without a file is nowhere")
    }
}
