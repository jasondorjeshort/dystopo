package io.github.jasondorjeshort.dystopo.app.search

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * T509: the search states' files are named from the package's data dir, not from `Context.getFilesDir` (whose existence
 * check is a StrictMode disk read on the UI thread, caught in the first composition at launch).
 */
class PlaceSearchFilesTest {
    @Test
    fun theFilesRootIsTheDataDirsFilesFolder() {
        assertEquals(File("/data/user/0/io.example/files"), PlaceSearch.filesRootOf("/data/user/0/io.example"))
    }

    @Test
    fun theViewedEarlierIndexKeepsItsPlace() {
        // The path T439 wrote before T509: files/search/viewed-earlier-search.idx; an index kept on a phone stays found.
        val root = File("/data/user/0/io.example/files")
        assertEquals(File(File(root, "search"), "viewed-earlier-search.idx"), PlaceSearch.viewedIndexFile(root))
    }

    /** T587b: a result says the area's own name, as the Offline maps row does, never the name its files are mounted under. */
    @Test
    fun aResultOfAFilesAreaSaysTheAreasOwnName() {
        val box = AreaOfInterest(AreaShape.Box(-121.95, 46.68, -121.45, 46.98), 6, 14, "Paradise")
        fun record(id: String, name: String, pack: String?, at: Long) = Areas.Record(id, name, box, createdAt = at, state = "done", pack = pack)
        val records = listOf(record("a1", "rainier", "rainier (file)", 1), record("a2", "My walks", "paths (file 2)", 2), record("a3", "paths", "paths (file)", 3), record("a4", "Paradise", null, 4))
        assertEquals("rainier", PlaceSearch.shownName("rainier (file)", records))
        assertEquals("My walks", PlaceSearch.shownName("paths (file 2)", records), "a renamed area; not the other of that name")
        assertEquals("paths", PlaceSearch.shownName("paths (file)", records))
        assertEquals("Paradise", PlaceSearch.shownName("Paradise", records), "a map's or an area's own name stays")
        assertEquals("older (file)", PlaceSearch.shownName("older (file)", records), "no record yet")
    }

    @Test
    fun namingTheFilesTouchesNoDisk() {
        // A root that does not exist: naming the file neither fails nor makes the folder (getFilesDir would).
        val root = File(System.getProperty("java.io.tmpdir"), "t509-absent-" + System.nanoTime())
        PlaceSearch.viewedIndexFile(PlaceSearch.filesRootOf(root.path))
        assertFalse(root.exists())
    }
}
