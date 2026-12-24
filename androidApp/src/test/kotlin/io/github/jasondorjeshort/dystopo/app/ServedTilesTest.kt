package io.github.jasondorjeshort.dystopo.app

import kotlin.test.Test
import kotlin.test.assertEquals

/** T565b: only a tile in view that another copy answers now is drawn again, and only once ([ServedTiles]). */
class ServedTilesTest {
    private val a = ServedTiles.Tile("osm", 12, 1, 1)
    private val b = ServedTiles.Tile("osm", 12, 2, 1)

    @Test
    fun aTileWhoseCopyChangedIsToldOnce() {
        val s = ServedTiles()
        s.note(a, "map:x", expires = false)
        s.note(b, "map:x", expires = false)
        assertEquals(emptyList(), s.stale({ true }) { "map:x" })
        val now = { t: ServedTiles.Tile -> if (t == a) "s/osm" else "map:x" }
        assertEquals(emptyList(), s.stale({ it != a }, now), "out of view")
        assertEquals(listOf(a), s.stale({ true }, now))
        assertEquals(emptyList(), s.stale({ true }, now), "told once; the map asks for it again and it is noted anew")
    }

    @Test
    fun aTileThatExpiresAndOneThatWentAreLeftToTheMap() {
        val s = ServedTiles()
        s.note(a, null, expires = true)
        s.note(b, "s/osm", expires = false)
        assertEquals(emptyList(), s.stale({ true }) { if (it == a) "s/osm" else null }, "a tile no longer held stays drawn")
    }

    @Test
    fun aTileOnlineMadeOrCutIsStaleOnceACopyHoldsIt() {
        val s = ServedTiles(keep = 1)
        s.note(b, null, expires = false)
        s.note(a, null, expires = false)
        assertEquals(listOf(a), s.stale({ true }) { "s/osm" }, "the older one is forgotten")
    }
}
