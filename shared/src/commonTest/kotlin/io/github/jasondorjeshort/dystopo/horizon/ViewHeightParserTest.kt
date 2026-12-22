package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T533 (ADR 0085's specification section 2): the height control's typed heights: the units, `FL<nnn>`, the refusals, the entries. */
class ViewHeightParserTest {
    private val M = ContourUnits.METERS
    private val FT = ContourUnits.FEET

    private fun ok(text: String, entry: HeightEntry, units: ContourUnits = M): TypedHeight.Ok =
        assertIs<TypedHeight.Ok>(ViewHeightParser.parse(text, entry, units), "$text is a height")

    private fun metres(text: String, units: ContourUnits = M): Double = (ok(text, HeightEntry.ABOVE_SEA, units).height as Height.AboveSea).m

    @Test
    fun aBareNumberFollowsTheUnitSetting() {
        assertEquals(3000.0, metres("3000"))
        assertEquals(914.4, metres("3000", FT), 1e-9)
    }

    @Test
    fun aNamedUnitWinsOverTheSetting() {
        for (t in listOf("3000 m", "3000m", "3000 M", "3000 metres", "3000 meters")) assertEquals(3000.0, metres(t, FT), 1e-9, t)
        for (t in listOf("3000 ft", "3000ft", "3000 feet", "3000'", "3000\u2019")) assertEquals(914.4, metres(t, M), 1e-9, t)
    }

    @Test
    fun groupsDecimalsAndSigns() {
        for (t in listOf("12,000", "12 000", "12\u00a0000", " 12000 ", "+12000", "12,000 m")) assertEquals(12000.0, metres(t), t)
        assertEquals(1500.5, metres("1500.5"))
        assertEquals(-430.0, metres("-430"))
        assertEquals(-430.0, metres("\u2212430"))
    }

    @Test
    fun theEntrySaysAboveWhat() {
        assertEquals(Height.AboveGround(50.0), ok("50", HeightEntry.ABOVE_GROUND).height)
        assertEquals(Height.AboveGround(5000.0), ok("5000", HeightEntry.IN_THE_AIR).height)
        assertEquals(Height.AboveSea(50.0), ok("50", HeightEntry.ABOVE_SEA).height)
    }

    @Test
    fun aFlightLevelIsHundredsOfFeetAboveTheSeaUnderAnyEntryAndUnit() {
        for (u in ContourUnits.entries) for (e in listOf(HeightEntry.ABOVE_GROUND, HeightEntry.ABOVE_SEA, HeightEntry.IN_THE_AIR)) for (t in listOf("FL350", "fl350", "Fl 350", " FL350 ")) {
            val r = ok(t, e, u)
            assertEquals(35_000 * 0.3048, (r.height as Height.AboveSea).m, 1e-6, t)
            assertEquals(350, r.flightLevel)
        }
        assertEquals(50, ok("FL050", HeightEntry.ABOVE_SEA).flightLevel)
        assertNull(ok("35000 ft", HeightEntry.ABOVE_SEA).flightLevel, "a plain height is not a flight level")
    }

    @Test
    fun whatIsNotAHeightIsRefusedNamingTheForms() {
        for (u in ContourUnits.entries) for (t in listOf("", " ", "high", "FL", "FL3500", "FL-10", "FL35.5", "350FL", "3000 km", "3 miles", "12,00", "3,5", "3.000", "1e4", "NaN", "Infinity", "--5", "3000 m 2")) {
            val r = assertIs<TypedHeight.Refused>(ViewHeightParser.parse(t, HeightEntry.ABOVE_SEA, u), "'$t' is refused")
            for (w in listOf("3000 m", "9800 ft", "FL350", if (u == FT) "feet" else "metres")) assertTrue(w in r.line, "'$t': ${r.line} names $w")
        }
    }

    @Test
    fun outOfRangeIsRefusedWithTheRange() {
        fun refused(t: String, e: HeightEntry, u: ContourUnits = M) = assertIs<TypedHeight.Refused>(ViewHeightParser.parse(t, e, u), t).line
        assertEquals("Type a height from 0 m to 20000 m above the ground, or a flight level such as FL350.", refused("-1", HeightEntry.ABOVE_GROUND))
        assertEquals("Type a height from -500 m to 20000 m above sea level, or a flight level such as FL350.", refused("20001", HeightEntry.ABOVE_SEA))
        assertTrue("65617 ft" in refused("70000", HeightEntry.IN_THE_AIR, FT))
        assertEquals(20_000.0, metres("20000"))
        assertTrue("above sea level" in refused("FL999", HeightEntry.ABOVE_GROUND), "a flight level is above the sea whatever the entry")
    }

    @Test
    fun anEntryIsReadFromTheHeight() {
        assertEquals(HeightEntry.GROUND, HeightEntry.of(Height.Ground))
        assertEquals(HeightEntry.ABOVE_GROUND, HeightEntry.of(Height.AboveGround(299.0)))
        assertEquals(HeightEntry.IN_THE_AIR, HeightEntry.of(Height.AboveGround(300.0)))
        assertEquals(HeightEntry.IN_THE_AIR, HeightEntry.of(Height.AboveGround(HeightEntry.IN_THE_AIR_M)))
        assertEquals(HeightEntry.ABOVE_SEA, HeightEntry.of(Height.AboveSea(9000.0)))
        assertNull(HeightEntry.of(Height.FromSource))
    }
}
