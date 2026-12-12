package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.packs.HeldHere.Holding
import io.github.jasondorjeshort.dystopo.packs.HeldHere.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T475: [HeldAround], a "Download around Paradise" circle (Mount Rainier, public) against maps and areas. */
class HeldAroundTest {
    /** The circle the search box's offer would open: 3 miles around Paradise, z8 to z15 (`AreaPicker.startAround`). */
    private val circle = AreaOfInterest.around(AreaPoint(46.7864, -121.7366), 4828.0, 8, 15)
    private val wholeBox = PackBounds(-121.95, 46.68, -121.45, 46.98) // the Rainier pack's box: the circle well inside
    private val westHalf = PackBounds(-121.95, 46.68, -121.7366, 46.98) // up to the circle's centre line

    private fun map(box: PackBounds, vector: Int?, dem: Int?, off: Boolean = false) =
        Holding("rainier", Kind.MAP, box, vector, dem, routing = vector != null, off = off)

    private fun area(name: String, a: AreaOfInterest): Holding {
        val sets = HashMap<Int, TileSet>()
        return Holding(name, Kind.AREA, a.bounds, a.maxZoom, a.demMaxZoom ?: a.maxZoom, routing = false, cells = { z, x, y ->
            sets.getOrPut(z) { TileCover.of(a, z) }.contains(x, y)
        })
    }

    private fun boxArea(name: String, box: PackBounds, maxZoom: Int, demMaxZoom: Int? = null) =
        area(name, AreaOfInterest(AreaShape.Box(box.minLon, box.minLat, box.maxLon, box.maxLat), 8, maxZoom, name, demMaxZoom))

    @Test
    fun aFullAreaAroundItHoldsEveryCell() {
        val r = HeldAround.held(circle, "full", listOf(boxArea("Paradise", wholeBox, 15)))
        assertTrue(r.held, "${r.json()}")
        assertEquals(14, r.zoom)
        assertTrue(r.cells in 20..200, "the circle's cells at z14: ${r.cells}")
        assertEquals(r.cells, r.heldCells)
    }

    @Test
    fun theSameCircleDownloadedBeforeIsHeld() {
        // "Download around Paradise" done, then Paradise chosen again: the offer would fetch nothing new.
        assertTrue(HeldAround.held(circle, "full", listOf(area("Paradise", circle))).held)
    }

    @Test
    fun aPartlyHeldCircleIsOffered() {
        val r = HeldAround.held(circle, "full", listOf(boxArea("West", westHalf, 15)))
        assertFalse(r.held)
        assertTrue(r.heldCells in 1 until r.cells, "${r.json()}")
    }

    @Test
    fun aCoarserDetailIsNotHeldAtFull() {
        val less = HeldAround.held(circle, "full", listOf(boxArea("Less", wholeBox, 13)))
        assertFalse(less.held)
        assertEquals(0, less.heldCells)
        val medium = HeldAround.held(circle, "full", listOf(map(wholeBox, 14, 13)))
        assertFalse(medium.held)
        // At the coarser detail asked, the same holdings hold it.
        assertTrue(HeldAround.held(circle, "less", listOf(boxArea("Less", wholeBox, 13))).held)
        assertTrue(HeldAround.held(circle, "medium", listOf(map(wholeBox, 14, 13))).held)
    }

    @Test
    fun aPackHoldsIt() {
        assertTrue(HeldAround.held(circle, "full", listOf(map(wholeBox, 14, 14))).held)
        // A pack and an area each holding a half hold it together.
        val eastHalf = PackBounds(-121.7366, 46.68, -121.45, 46.98)
        assertTrue(HeldAround.held(circle, "full", listOf(map(eastHalf, 14, 14), boxArea("West", westHalf, 15))).held)
    }

    @Test
    fun nothingOrAMapThatIsOffHoldsNothing() {
        val none = HeldAround.held(circle, "full", emptyList())
        assertFalse(none.held)
        assertTrue(none.cells > 0)
        assertFalse(HeldAround.held(circle, "full", listOf(map(wholeBox, 14, 14, off = true))).held)
        assertFalse(HeldAround.held(circle, "full", listOf(map(wholeBox, 14, null))).held) // a map without elevation is low detail
    }
}
