package io.github.jasondorjeshort.dystopo.app.gnss

import io.github.jasondorjeshort.dystopo.gnss.Constellation
import io.github.jasondorjeshort.dystopo.gnss.GnssCases
import io.github.jasondorjeshort.dystopo.gnss.Satellite
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T535: the sky plot's count of satellites listed when none is heard, and its line in words. */
class SkyPlotCountTest {
    private fun hollow(n: Int): List<Satellite> =
        (1..n).map { i -> Satellite(Constellation.entries[i % 4], i, 0.0, (i * 7 % 85).toDouble(), (i * 37 % 360).toDouble(), used = false, almanac = true) }

    @Test
    fun thirtyHollowMarks() {
        val sats = hollow(30)
        assertEquals(30, SkyHearing.listedUnheard(sats))
        assertEquals("Hearing 0 of 30 satellites: indoors or in an aircraft?", GnssText.hearingNone(SkyHearing.listedUnheard(sats)!!))
    }

    @Test
    fun theUnheardCaseIsThirty() {
        assertEquals(30, SkyHearing.listedUnheard(GnssCases.of(GnssCases.UNHEARD)!!))
    }

    @Test
    fun aSecondBandCountsOnce() {
        val sats = hollow(3)
        assertEquals(3, SkyHearing.listedUnheard(sats + sats[0].copy(carrierHz = 1_176_450_000.0)))
    }

    @Test
    fun oneHeardSaysNothing() {
        val sats = hollow(30).toMutableList()
        sats[4] = sats[4].copy(cn0 = 21.0)
        assertNull(SkyHearing.listedUnheard(sats))
        assertNull(SkyHearing.listedUnheard(GnssCases.of(GnssCases.INDOORS)!!))
    }

    @Test
    fun noneListedSaysNothing() {
        assertNull(SkyHearing.listedUnheard(emptyList()))
    }

    @Test
    fun oneSatelliteIsSingular() {
        assertEquals("Hearing 0 of 1 satellite: indoors or in an aircraft?", GnssText.hearingNone(1))
    }
}
