package io.github.jasondorjeshort.dystopo.aircraft

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T539: which flights get a label where many are in view ([AircraftRules.labelled]). */
class AircraftCrowdRuleTest {
    private val crowd = AircraftFixtures.crowd()
    private val view = AircraftRules.LabelView(46.9479, -123.0103, 47.9479, -121.6103) // centred on the airport, all sixty inside
    private fun hex(i: Int) = "c000" + i.toString(16).padStart(2, '0')

    @Test
    fun theCapIsSmallAtZ8AndGrowsByZoom() {
        assertEquals(listOf(6, 7, 12, 14, 30, 78), listOf(4.0, 7.0, 8.0, 8.4, 10.0, 12.0).map(AircraftRules::labelCap))
        assertEquals(AircraftRules.LABEL_MAX_COUNT, AircraftRules.labelCap(18.0))
        val caps = (0..180).map { AircraftRules.labelCap(it / 10.0) }
        assertEquals(caps.sorted(), caps, "never fewer closer in")
    }

    @Test
    fun aCrowdAtZ84IsLabelledNearestTheCentreFirstAndNoneOnTheGround() {
        val got = AircraftRules.labelled(crowd.shuffled(kotlin.random.Random(1)), 8.4, view, null)
        // The spiral's order is the distance from the centre; 0 and 10 stand on the ground.
        assertEquals((1..15).filter { it != 10 }.map(::hex), got)
        assertEquals(7, AircraftRules.labelled(crowd, 7.0, view, null).size)
        assertEquals(30, AircraftRules.labelled(crowd, 10.0, view, null).size)
        assertEquals(54, AircraftRules.labelled(crowd, 13.0, view, null).size, "every one in the air once the cap allows")
    }

    @Test
    fun theSelectedOneComesFirstWithinTheCapWhereverItIs() {
        val far = AircraftRules.labelled(crowd, 8.4, view, hex(59))
        assertEquals(listOf(hex(59)) + (1..14).filter { it != 10 }.map(::hex), far)
        assertEquals(14, far.size)
        assertEquals(hex(10), AircraftRules.labelled(crowd, 8.4, view, hex(10)).first(), "on the ground, but selected")
        val near = AircraftRules.labelled(crowd, 8.4, view, hex(3))
        assertEquals(near.size, near.toSet().size, "not twice")
        assertEquals((1..15).filter { it != 10 }.map(::hex), AircraftRules.labelled(crowd, 8.4, view, "ffffff"), "a selection no longer drawn takes no room")
    }

    @Test
    fun onlyTheOnesInViewTakeRoom() {
        val east = AircraftRules.LabelView(47.2, -122.2, 47.7, -121.7)
        val got = AircraftRules.labelled(crowd, 8.4, east, null)
        assertTrue(got.isNotEmpty())
        for (h in got) assertTrue(crowd.first { it.hex == h }.let { it.lon >= -122.2 && it.lat in 47.2..47.7 }, h)
    }

    @Test
    fun acrossTheAntimeridianBothSidesAreInView() {
        val r = crowd[1].report
        fun at(hex: String, lon: Double) = crowd[1].copy(report = r.copy(hex = hex, lat = 0.0, lon = lon), lat = 0.0, lon = lon)
        val two = listOf(at("a", 179.5), at("b", -179.8), at("c", 170.0))
        for (box in listOf(AircraftRules.LabelView(-1.0, 179.0, 1.0, 181.0), AircraftRules.LabelView(-1.0, 179.0, 1.0, -179.0)))
            assertEquals(listOf("b", "a"), AircraftRules.labelled(two, 8.4, box, null))
    }

    @Test
    fun farOutOverManyHundredsOnlyTheSelectedOneIsNamed() {
        val many = (0 until 6).flatMap { k -> crowd.map { a -> a.copy(report = a.report.copy(hex = "$k${a.hex}")) } }
        assertEquals(emptyList(), AircraftRules.labelled(many, 6.0, view, null))
        assertEquals(listOf("0" + hex(5)), AircraftRules.labelled(many, 6.0, view, "0" + hex(5)))
        assertFalse(AircraftRules.labelled(many, 8.0, view, null).isEmpty())
    }
}
