package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.boundaries.Regions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T447: the regions build over synthetic rows (no Natural Earth input): ids, the outline rule, the fit, the zoom choice. */
class RegionMasksTest {
    private fun square(lat: Double, lon: Double, sizeDeg: Double): List<AreaPoint> =
        listOf(AreaPoint(lat, lon), AreaPoint(lat, lon + sizeDeg), AreaPoint(lat + sizeDeg, lon + sizeDeg), AreaPoint(lat + sizeDeg, lon), AreaPoint(lat, lon))

    private fun row(adm1: String, iso: String?, country: String = "USA", polygons: List<Polygon> = listOf(listOf(square(46.0, -121.0, 1.0)))) =
        NaturalEarthAdmin1.Row(adm1, iso, "Name $adm1", "State", country, polygons)

    @Test
    fun theIdIsTheIsoCodeWhenWellFormedAndUniqueElseTheAdm1Code() {
        val rows = listOf(row("USA-1", "US-WA"), row("PHL-1", "PH-MNL"), row("PHL-2", "PH-MNL"), row("ATA-1", "AQ-X02~"), row("RUS-1", null))
        val ids = NaturalEarthAdmin1.ids(rows)
        assertEquals(listOf("US-WA", "PHL-1", "PHL-2", "ATA-1", "RUS-1"), rows.map { ids.getValue(it) })
    }

    @Test
    fun anIsletBelowTheToleranceIsLeftOutButARegionKeepsItsLargestRing() {
        val main = square(46.0, -121.0, 1.0)
        val islet = square(46.0, -123.0, 0.01) // about 1 km across, under 5 km
        val (rings, worst, dropped) = RegionMasks.outline(listOf(listOf(main), listOf(islet)), 5000.0)
        assertEquals(1, rings.size)
        assertEquals(1, dropped)
        assertTrue(worst < 5000.0 * 1.5, "deviation $worst m")
        assertTrue(CountriesCommandSigned.ccw(rings.single()), "an outer ring is counter-clockwise")
        // A region that is only an islet keeps it (as a triangle at least).
        val (tiny, _, droppedTiny) = RegionMasks.outline(listOf(listOf(islet)), 5000.0)
        assertEquals(1, tiny.size)
        assertEquals(0, droppedTiny)
        // The mask holds the islet anyway, and the outline lies in the mask.
        val p = RegionMasks.prepare(row("USA-2", "US-XX", polygons = listOf(listOf(main), listOf(islet))), "US-XX")
        val m = RegionMasks.mask(p.polygons, 11)
        val f = io.github.jasondorjeshort.dystopo.sources.Footprint("US-XX", "test", "test", m)
        assertTrue(f.covers(-122.995, 46.005))
        assertEquals(0, RegionMasks.outlineOutsideMask(p.rings, f))
    }

    @Test
    fun theFitLeavesOutTheSmallestCountriesFirstAndTheThresholdIsTheLargestLeftOut() {
        fun line(id: String, country: String, maskChars: Int, ringSize: Double): RegionMasks.Line {
            val p = RegionMasks.Prepared(row(id, null, country), id, emptyList(), listOf(square(46.0, -121.0, ringSize)), 0.0, 0)
            val t = TileSet(10).apply { for (i in 0 until maskChars) addRow(i * 2, 0, 0) }
            return RegionMasks.Line(p, Regions.line(id, country, "N", "T", p.rings, t), t)
        }
        val lines = mapOf("AAA" to listOf(line("A1", "AAA", 10, 1.0)), "BBB" to listOf(line("B1", "BBB", 10, 1.0)), "CCC" to listOf(line("C1", "CCC", 10, 1.0)))
        val candidates = mapOf("AAA" to 900_000.0, "BBB" to 350_000.0, "CCC" to 320_000.5)
        val all = RegionMasks.fit(11, candidates, lines, 0)
        assertEquals(listOf("AAA", "BBB", "CCC"), all.kept)
        assertEquals(300_000.0, all.thresholdKm2)
        // A budget so small only one country's lines fit: the two smallest go, the threshold is BBB's area rounded up.
        val one = lines.getValue("AAA").single()
        val fit = RegionMasks.fit(11, candidates, lines, RegionMasks.OUTLINE_BUDGET - one.outlineBytes - one.outlineBytes / 2)
        assertEquals(listOf("AAA"), fit.kept)
        assertEquals(listOf("BBB", "CCC"), fit.leftOut)
        assertEquals(350_000.0, fit.thresholdKm2)
    }

    @Test
    fun theZoomWithTheSmallerOverreachShips() {
        val z10 = RegionMasks.Fit(10, listOf("A", "B"), emptyList(), 300_000.0, emptyList(), 0, 0)
        val z11 = RegionMasks.Fit(11, listOf("A"), listOf("B"), 400_000.0, emptyList(), 0, 0)
        assertEquals(11, RegionMasks.choose(listOf(z10, z11), mapOf(10 to 66.5, 11 to 34.3)).z)
        assertEquals(10, RegionMasks.choose(listOf(z10, z11), mapOf(10 to 30.0, 11 to 34.3)).z)
    }
}

/** The orientation the bundled outlines keep (outer rings counter-clockwise with longitude as x). */
private object CountriesCommandSigned {
    fun ccw(ring: List<AreaPoint>) = io.github.jasondorjeshort.dystopo.devtool.CountriesCommand.signedArea(ring) > 0
}
