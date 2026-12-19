package io.github.jasondorjeshort.dystopo.app.search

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

    @Test
    fun namingTheFilesTouchesNoDisk() {
        // A root that does not exist: naming the file neither fails nor makes the folder (getFilesDir would).
        val root = File(System.getProperty("java.io.tmpdir"), "t509-absent-" + System.nanoTime())
        PlaceSearch.viewedIndexFile(PlaceSearch.filesRootOf(root.path))
        assertFalse(root.exists())
    }
}
