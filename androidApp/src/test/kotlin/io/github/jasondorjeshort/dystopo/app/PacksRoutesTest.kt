package io.github.jasondorjeshort.dystopo.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PacksRoutesTest {
    /** T589: the list's older route is the areas' to answer; the pack routes, asked first, must not answer it with a 404. */
    @Test
    fun theListsOlderRouteIsLeftToTheAreas() {
        assertFalse(PacksRoutes.takes("/packs/ui"))
        assertFalse(PacksRoutes.takes("/areas/ui"))
        for (p in listOf("/packs", "/packs/catalog", "/packs/download", "/packs/rainier")) assertTrue(PacksRoutes.takes(p), p)
    }
}
