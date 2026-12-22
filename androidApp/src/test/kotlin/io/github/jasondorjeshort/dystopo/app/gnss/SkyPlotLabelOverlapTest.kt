package io.github.jasondorjeshort.dystopo.app.gnss

import io.github.jasondorjeshort.dystopo.gnss.GnssCases
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import io.github.jasondorjeshort.dystopo.horizon.RimGeometry
import io.github.jasondorjeshort.dystopo.horizon.RimPt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T535: no satellite's number on the sky plot overlaps a ring label, a compass letter or the north mark ([SatNumbers]),
 * with one satellite by the 60 degree ring's label and one at the N marker (the owner's screenshot of 2026-12-02: "460°").
 * Text is measured as a sans face measures it: 0.56 of the size per character, ascent −0.93 and descent 0.24 of it.
 */
class SkyPlotLabelOverlapTest {
    private fun width(sizePx: Double): (String) -> Double = { s -> s.length * sizePx * 0.56 }

    private fun numbers(rim: RimGeometry, dp: Double, blocked: List<RimBox>): List<Pair<String, RimBox>> {
        val size = 10.5 * dp
        return GnssCases.of(GnssCases.UNHEARD)!!.map { s ->
            val p = rim.at(s.elevationDeg, s.azimuthDeg)
            val label = s.svid.toString()
            s.id to SatNumbers.place(p, 8 * dp, width(size)(label), -0.93 * size, 0.24 * size, dp, blocked)
        }
    }

    private fun blocked(rim: RimGeometry, dp: Double): List<RimBox> =
        SatNumbers.labelBoxes(rim, width(12 * dp), -0.93 * 12 * dp, 0.24 * 12 * dp, width(RimGeometry.COMPASS_DP * dp), -0.93 * RimGeometry.COMPASS_DP * dp, 0.24 * RimGeometry.COMPASS_DP * dp)

    private fun noOverlap(rim: RimGeometry, dp: Double) {
        val labels = blocked(rim, dp)
        assertEquals(8, labels.size - (if (rim.beyondDeg > 0) 1 else 0), "three ring labels, four letters, the north mark")
        for ((id, box) in numbers(rim, dp, labels)) for (l in labels) assertTrue(!box.overlaps(l), "$id's number $box overlaps a label $l (rotation ${rim.rotationDeg})")
    }

    @Test
    fun theFixtureWouldOverlapBeforeT535() {
        // Placed as T307 did (always on the right), the 60 degree ring's label and the N marker are both hit.
        val dp = 2.625
        val rim = RimGeometry.of(1080.0, 1080.0, dp, 0.0)
        val labels = blocked(rim, dp)
        val before = numbers(rim, dp, emptyList()).filter { (_, b) -> labels.any { it.overlaps(b) } }.map { it.first }
        assertTrue("gps-10" in before, "the 60° ring's neighbour: $before")
        assertTrue("glonass-1" in before, "the N marker's neighbour: $before")
    }

    @Test
    fun noNumberOverlapsALabelNorthUp() = noOverlap(RimGeometry.of(1080.0, 1080.0, 2.625, 0.0), 2.625)

    @Test
    fun noNumberOverlapsALabelTurned() {
        for (rot in listOf(15.0, 90.0, 200.0, 333.0)) noOverlap(RimGeometry.of(1080.0, 1080.0, 2.625, rot), 2.625)
    }

    @Test
    fun noNumberOverlapsALabelOnASmallPlotAndPastTheLevel() {
        noOverlap(RimGeometry.of(720.0, 720.0, 2.0, 0.0), 2.0)
        noOverlap(RimGeometry.of(1080.0, 1080.0, 2.625, 0.0, beyondDeg = 7.0), 2.625)
    }

    @Test
    fun aClearNumberStaysOnTheRight() {
        val p = RimPt(500.0, 500.0)
        val box = SatNumbers.place(p, 21.0, 30.0, -25.0, 6.0, 2.625, listOf(RimBox(0.0, 0.0, 10.0, 10.0)))
        assertEquals(500.0 + 21.0 + 3 * 2.625, box.left, 1e-9)
    }
}
