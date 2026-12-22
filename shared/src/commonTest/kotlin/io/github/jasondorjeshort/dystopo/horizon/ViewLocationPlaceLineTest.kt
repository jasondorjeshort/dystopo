package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T531 (ADR 0085's specification section 4): the place line at a chosen point, its place, height and flights' time. */
class ViewLocationPlaceLineTest {
    // Mont Blanc's summit and the Aiguille du Goûter (public places; coordinates rounded).
    private val summit = HorizonPoint(45.8326, 6.8652, "Mont Blanc", 4806.0)
    private val gouter = ViewLocationPlaceLine.Named("Aiguille du Goûter", 45.8508, 6.8261)
    private val chamonix = ViewLocationPlaceLine.Named("Chamonix-Mont-Blanc", 45.9237, 6.8694)
    private val pst = -8 * 3_600_000L

    private fun fixAt(p: HorizonPoint, height: Height? = null, ground: Double? = 4800.0) =
        ViewLocationResolver.resolve(ViewLocationSource.At(p, ViewVia.LONG_PRESS), height, null, down = false, flying = false, groundM = ground)!!

    @Test
    fun thePlace() {
        // Chosen by name: "At <name>", whatever names are held near it.
        assertEquals("At Mont Blanc" to "named", ViewLocationPlaceLine.place(summit, listOf(gouter)))
        // A bare point 1.1 km from the Goûter (held) and 9 km from Chamonix: the nearest within 5 km.
        val bare = HorizonPoint(45.8428, 6.8352)
        assertEquals("Near Aiguille du Goûter" to "near", ViewLocationPlaceLine.place(bare, listOf(chamonix, gouter)))
        // Nothing held within 5 km: the coordinates to two decimals (about 1 km).
        assertEquals("45.84, 6.84" to "coords", ViewLocationPlaceLine.place(bare, listOf(chamonix)))
        assertEquals("45.84, 6.84" to "coords", ViewLocationPlaceLine.place(bare, emptyList()))
        // Southern and western hemispheres keep their signs; a rounded zero has none.
        assertEquals("-33.87, -70.01", ViewLocationPlaceLine.coords(-33.8731, -70.0094))
        assertEquals("0.00, 0.00", ViewLocationPlaceLine.coords(-0.001, 0.001))
        // The 5 km edge: inside named, outside not.
        val edge = ViewLocationPlaceLine.Named("Edge", bare.lat + 4_990.0 / 111_195.0, bare.lon)
        assertEquals("Near Edge", ViewLocationPlaceLine.place(bare, listOf(edge)).first)
        val past = ViewLocationPlaceLine.Named("Past", bare.lat + 5_010.0 / 111_195.0, bare.lon)
        assertEquals("coords", ViewLocationPlaceLine.place(bare, listOf(past)).second)
    }

    @Test
    fun theFlightsTime() {
        // 2026-12-21 22:05 UTC: 14:05 at UTC-8, the next day's 03:35 at UTC+5:30, 22:05 at UTC (zero), 2:05 PM on a 12-hour phone.
        val t = 1_798_063_500_000L - 1_798_063_500_000L % 86_400_000L + (22 * 60 + 5) * 60_000L
        assertEquals("Flights as of 14:05 UTC-8", ViewLocationPlaceLine.asOf(t, pst))
        assertEquals("Flights as of 03:35 UTC+5:30", ViewLocationPlaceLine.asOf(t, 5 * 3_600_000L + 30 * 60_000L))
        assertEquals("Flights as of 22:05 UTC", ViewLocationPlaceLine.asOf(t, 0L))
        assertEquals("Flights as of 2:05\u202FPM UTC-8".replace("\u202F", io.github.jasondorjeshort.dystopo.nav.ClockText.SPACE), ViewLocationPlaceLine.asOf(t, pst, io.github.jasondorjeshort.dystopo.nav.ClockStyle.H12))
        assertEquals("UTC-7", ViewLocationPlaceLine.utcOffset(-7 * 3_600_000L))
        assertEquals("UTC-3:30", ViewLocationPlaceLine.utcOffset(-(3 * 3_600_000L + 30 * 60_000L)))
    }

    @Test
    fun theWholeLine() {
        val t = 1_798_063_500_000L - 1_798_063_500_000L % 86_400_000L + (22 * 60 + 5) * 60_000L
        // On the ground, flights answered: the place and the time; no distance or direction from the phone.
        val ground = ViewLocationPlaceLine.line(fixAt(summit), summit, emptyList(), ContourUnits.METERS, t, pst)
        assertEquals("At Mont Blanc · Flights as of 14:05 UTC-8", ground.text)
        assertTrue(ground.moved)
        assertEquals("named", ground.kind)
        assertNull(ground.distanceM)
        // Flights not drawn, or not yet answered here: the place alone.
        assertEquals("At Mont Blanc", ViewLocationPlaceLine.line(fixAt(summit), summit, emptyList(), ContourUnits.METERS, null, pst).text)
        // A height that is not the ground: said, in the user's units.
        val bare = HorizonPoint(45.8428, 6.8352)
        val msl = fixAt(bare, Height.AboveSea(6000.0), ground = 3800.0)
        assertEquals("Near Aiguille du Goûter · 6000 m above sea level · Flights as of 14:05 UTC-8", ViewLocationPlaceLine.line(msl, bare, listOf(gouter), ContourUnits.METERS, t, pst).text)
        assertEquals("45.84, 6.84 · 19685 ft above sea level", ViewLocationPlaceLine.line(msl, bare, emptyList(), ContourUnits.FEET, null, pst).text)
        assertEquals("45.84, 6.84 · About 19685 ft above sea level", ViewLocationPlaceLine.line(msl, bare, emptyList(), ContourUnits.FEET, null, pst, about = true).text) // T533: a flight level
        assertEquals("45.84, 6.84 · 300 m above ground", ViewLocationPlaceLine.line(fixAt(bare, Height.AboveGround(300.0), 3800.0), bare, emptyList(), ContourUnits.METERS, null, pst).text)
        // Clamped under the ground: on the ground, no height said.
        assertEquals("45.84, 6.84", ViewLocationPlaceLine.line(fixAt(bare, Height.AboveSea(100.0), 3800.0), bare, emptyList(), ContourUnits.METERS, null, pst).text)
        // No ground held: the height is unknown, said so (section 1).
        assertEquals("At Mont Blanc · Height unknown", ViewLocationPlaceLine.line(fixAt(summit, ground = null), summit, emptyList(), ContourUnits.METERS, null, pst).text)
        assertEquals("45.84, 6.84 · Height unknown", ViewLocationPlaceLine.line(fixAt(bare, Height.AboveGround(300.0), null), bare, emptyList(), ContourUnits.METERS, null, pst).text)
    }
}
