package io.github.jasondorjeshort.dystopo.aircraft

import kotlin.math.pow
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

    /** The crowd with the aircraft at [which] declaring an emergency. */
    private fun emergencies(which: Set<Int>) =
        crowd.mapIndexed { i, a -> if (i in which) a.copy(report = a.report.copy(squawk = "7700")) else a }

    /** [hex] at [eastDp], [southDp] from (0, 0) on the screen at z8.4. */
    private fun at(hex: String, eastDp: Double, southDp: Double): AircraftNow {
        val deg = 360 / (512 * 2.0.pow(8.4))
        val lat = -southDp * deg
        val lon = eastDp * deg
        return crowd[1].copy(report = crowd[1].report.copy(hex = hex, lat = lat, lon = lon), lat = lat, lon = lon)
    }
    private val open = AircraftRules.LabelView(-1.0, -1.0, 1.0, 1.0)

    @Test
    fun aCrowdAtZ84FillsTheCapWithTheNearestThatHaveRoomAndNoneOnTheGround() {
        val got = AircraftRules.labelled(crowd.shuffled(kotlin.random.Random(1)), 8.4, view, null)
        // The spiral's order is the distance from the centre: the first eighteen stand too close; 20 and 30 are on the ground.
        assertEquals(listOf(19, 22, 23, 24, 25, 26, 27, 29, 33, 34, 35, 36, 37, 38).map(::hex), got)
        assertEquals(7, AircraftRules.labelled(crowd, 7.0, view, null).size)
        assertEquals(30, AircraftRules.labelled(crowd, 10.0, view, null).size)
        assertEquals(54, AircraftRules.labelled(crowd, 13.0, view, null).size, "every one in the air once the cap allows")
    }

    @Test
    fun aFlightWithNoFreeSideGivesItsLabelToOneFartherOut() {
        val cross = listOf(at("mid", 0.0, 0.0), at("n", 0.0, -25.0), at("s", 0.0, 25.0), at("e", 25.0, 0.0), at("w", -25.0, 0.0), at("far", 150.0, 150.0))
        val got = AircraftRules.labelled(cross, 8.4, open, null)
        assertEquals(setOf("n", "s", "e", "w", "far"), got.toSet())
        assertEquals("far", got.last(), "the nearest first still")
    }

    @Test
    fun theRoomIsTheScreensNotTheCompasss() {
        val row = (0..8).map { at("r$it", (it - 4) * 24.0, 0.0) }
        assertEquals(2, AircraftRules.labelled(row, 8.4, open, null).size, "side by side only the ends have room")
        assertEquals(9, AircraftRules.labelled(row, 8.4, open, null, bearingDeg = 90.0).size, "one above another, each has room beside it")
    }

    @Test
    fun thePicksHoldStillWhileTheAircraftMoveALittle() {
        fun nudged(k: Int): List<AircraftNow> {
            val n = if (k % 2 == 0) -0.001 else 0.001
            return crowd.mapIndexed { i, a -> a.copy(lat = a.lat + if (i % 2 == 0) -n else n, lon = a.lon + if (i % 3 == 0) -n else n) }
        }
        val without = (0 until 4).map { AircraftRules.labelled(nudged(it), 8.4, view, null).toSet() }.toSet()
        assertTrue(without.size > 1, "the case is one where the picks would change each time")
        var kept = emptyList<String>()
        val sets = (0 until 40).map { k -> AircraftRules.labelled(nudged(k), 8.4, view, null, kept = kept.toSet()).also { kept = it }.toSet() }
        assertEquals(1, sets.drop(3).toSet().size)
    }

    @Test
    fun theSelectedOneComesFirstWithinTheCapWhereverItIs() {
        val far = AircraftRules.labelled(crowd, 8.4, view, hex(59))
        assertEquals(hex(59), far.first())
        assertEquals(14, far.size)
        assertEquals(far.size, far.toSet().size, "not twice")
        assertEquals(hex(3), AircraftRules.labelled(crowd, 8.4, view, hex(3)).first(), "though it has no room")
        assertEquals(hex(10), AircraftRules.labelled(crowd, 8.4, view, hex(10)).first(), "on the ground, but selected")
        assertEquals(AircraftRules.labelled(crowd, 8.4, view, null), AircraftRules.labelled(crowd, 8.4, view, "ffffff"), "a selection no longer drawn takes no room")
    }

    @Test
    fun everyEmergencyInViewIsLabelledRightAfterTheSelectedOne() {
        val far = AircraftRules.labelled(emergencies(setOf(59, 2)), 8.4, view, hex(40))
        assertEquals(listOf(40, 2, 59).map(::hex), far.take(3), "the farthest too, and the one with no room")
        assertEquals(14, far.size, "the cap holds for the rest")
        assertEquals(54, AircraftRules.labelled(emergencies((0 until 60).toSet()), 8.4, view, null).size, "more emergencies than the cap: all in the air")
        val away = AircraftRules.LabelView(10.0, 10.0, 11.0, 11.0)
        assertEquals(emptyList(), AircraftRules.labelled(emergencies(setOf(59)), 8.4, away, null), "not one out of view")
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
        val one = many.map { a -> if (a.hex == "0" + hex(7)) a.copy(report = a.report.copy(squawk = "7600")) else a }
        assertEquals(listOf("0" + hex(7)), AircraftRules.labelled(one, 6.0, view, null), "and an emergency")
    }
}
