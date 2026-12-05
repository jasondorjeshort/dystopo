package io.github.jasondorjeshort.dystopo.sources.elevation

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.sources.Footprint
import io.github.jasondorjeshort.dystopo.sources.Footprints
import io.github.jasondorjeshort.dystopo.sources.SourceKind
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T446b: the computed order (ADR 0079 item 9 as amended) against the hand order it replaces, at every output cell size from
 * z8 to z15, and the footprint gate (item 10). No golden reads `best`, so this test and `compare --sources best-hand,best`
 * are what guard ADR 0079's prediction that no output changes outside the places the task listed.
 */
class SourceRankTest {
    private val registry = SourceRegistry.builtIn
    private val ids = SourceRank.HAND_ORDER

    /** Output cells of 256 px tiles at z8 to z15, each at the latitudes of the places the sources cover (0 to 70 degrees). */
    private val cells: List<Pair<String, Double>> = (8..15).flatMap { z ->
        listOf(0.0, 30.0, 40.0, 45.0, 47.0, 49.0, 55.0, 61.0, 64.0, 70.0).map { lat -> "z$z@$lat" to WebMercator.metersPerPixel(lat, z) }
    }

    /**
     * Where each source may have data, as shipped masks: its products' footprints; `3dep-1m` has none (an `ongoing`
     * search API), so the 10 m model's mask, which reaches past the US borders, stands in as its outer bound.
     */
    private fun masks(id: String): List<Footprint> {
        val ids = registry.getValue(id).dem!!.products.mapNotNull { it.footprint }.ifEmpty { if (id == "3dep-1m") listOf("3dep") else emptyList() }
        return ids.distinct().map { Footprints.byId(it) ?: error("no mask '$it'") }
    }

    private fun overlap(a: String, b: String): Boolean {
        val ma = masks(a)
        val mb = masks(b)
        return ma.any { x ->
            mb.any { y ->
                val (small, big) = if (x.tiles.size <= y.tiles.size) x to y else y to x
                var hit = false
                small.tiles.forEachRow { row, x0, x1 -> if (!hit) for (t in x0..x1) if (big.touches(small.z, t, row)) { hit = true; break } }
                hit
            }
        }
    }

    /** The pairs whose sources' masks overlap: only there can their order change an output. */
    private val overlapping: List<Pair<String, String>> by lazy {
        ids.flatMapIndexed { i, a -> ids.drop(i + 1).filter { b -> overlap(a, b) }.map { b -> a to b } }
    }

    /** Pairs (`winner over loser` as the hand order has them) that [order] puts the other way round. */
    private fun flipped(order: List<String>): Set<String> =
        overlapping.filter { (a, b) -> order.indexOf(a) > order.indexOf(b) }.map { (a, b) -> "$a over $b" }.toSet()

    @Test
    fun theOverlapsAreTheBordersAndCopernicus() {
        val notCopernicus = overlapping.filter { "copernicus" !in it.toList() }.map { "${it.first}/${it.second}" }.toSet()
        assertEquals(setOf("hrdem/3dep-1m", "hrdem/3dep", "3dep-1m/3dep", "bev-als-dtm/swissalti3d"), notCopernicus)
        assertEquals(ids.size - 1, overlapping.count { "copernicus" in it.toList() })
    }

    /**
     * Written and run before any override: the bare computed order against the hand order at every cell size. The survey
     * predicted two flips, each where a national survey is the authority inside its own country; both hold at every size.
     */
    @Test
    fun theComputedOrderFlipsTwoPairsAtEveryCellSize() {
        for ((name, cell) in cells) {
            val order = SourceRank.order(ids, cell, registry, withOverrides = false)
            assertEquals(setOf("bev-als-dtm over swissalti3d", "hrdem over 3dep-1m"), flipped(order), "$name (${cell.toInt()} m): $order")
        }
    }

    @Test
    fun withTheOverridesNoOverlappingPairFlips() {
        for ((name, cell) in cells) {
            val order = SourceRank.order(ids, cell, registry)
            assertEquals(emptySet(), flipped(order), "$name (${cell.toInt()} m): $order")
            assertEquals("copernicus", order.last(), name)
            // The 3DEP layer stacks as one (lidar over the 10 m model inside it): nothing between them overlaps it.
            val between = order.subList(order.indexOf("3dep-1m") + 1, order.indexOf("3dep"))
            assertTrue(between.none { overlap(it, "3dep") }, "$name: $between")
        }
    }

    @Test
    fun overridesAreFewExplainedAndEachNeeded() {
        val overrides = SourceRank.overrides(registry)
        assertTrue(overrides.size <= 3, "at most three entries carry priority (ADR 0079)")
        assertEquals(overrides.size, overrides.map { it.winner }.distinct().size)
        val needed = cells.flatMap { (_, cell) -> flipped(SourceRank.order(ids, cell, registry, withOverrides = false)) }.toSet()
        for (o in overrides) {
            assertTrue(o.why.length > 20, "${o.winner}: why")
            assertTrue("${o.winner} over ${o.over}" in needed, "${o.winner} over ${o.over} is not a flip the test shows")
        }
        assertEquals(needed, overrides.map { "${it.winner} over ${it.over}" }.toSet())
        assertEquals(true to SourceRank.Step.PRIORITY, SourceRank.decidedBy("bev-als-dtm", "swissalti3d", 10.0, registry))
    }

    @Test
    fun everyDemEntryRanks() {
        for (s in registry.sources.filter { it.kind == SourceKind.DEM }) SourceRank.entry(s)
        // The order is total and the same for any input order.
        for ((_, cell) in cells.take(3)) assertEquals(SourceRank.order(ids, cell, registry), SourceRank.order(ids.reversed(), cell, registry))
    }

    // ---- the steps on synthetic entries ----

    private val lidar = SourceRank.Entry("a-lidar", "Survey", "dtm", 1.0, null)
    private val tenM = SourceRank.Entry("b-ten", "Survey", "dtm", 10.0, "2026")
    private val dsm = SourceRank.Entry("c-dsm", "Global", "dsm", 30.0, "2015")

    @Test
    fun effectiveResolutionInStepsOfTwo() {
        assertEquals(0, SourceRank.effectiveStep(1.0, 0.5))
        assertEquals(SourceRank.effectiveStep(10.0, 15.0), SourceRank.effectiveStep(1.0, 15.0))
        assertEquals(SourceRank.effectiveStep(1.0, 24.0), SourceRank.effectiveStep(30.0, 24.0)) // within 1.4 times: one step
        assertTrue(SourceRank.effectiveStep(1.0, 5.0) < SourceRank.effectiveStep(10.0, 5.0))
        assertEquals(-1 to SourceRank.Step.RESOLUTION, SourceRank.decide(lidar, tenM, 5.0))
    }

    /** The critic's case: a newer 10 m model of the same provider never goes over 1 m lidar, from 11 m to 20 m cells or any. */
    @Test
    fun finerNativeBeforeTheCaptureDate() {
        for (cell in listOf(11.0, 15.0, 20.0, 40.0, 600.0)) assertEquals(-1 to SourceRank.Step.NATIVE, SourceRank.decide(lidar, tenM, cell), "$cell m")
    }

    @Test
    fun bareEarthOverASurfaceModelAtTheSameStep() {
        assertEquals(-1 to SourceRank.Step.TYPE, SourceRank.decide(tenM, dsm, 100.0))
        assertEquals(1 to SourceRank.Step.TYPE, SourceRank.decide(dsm, lidar, 600.0))
        assertEquals(1 to SourceRank.Step.RESOLUTION, SourceRank.decide(dsm, tenM, 10.0))
    }

    @Test
    fun theCaptureEndOnlyBetweenOneProvidersSources() {
        val older = SourceRank.Entry("a-old", "Survey", "dtm", 1.0, "2019")
        val newer = SourceRank.Entry("z-new", "Survey", "dtm", 1.0, "2023")
        assertEquals(1 to SourceRank.Step.CAPTURE, SourceRank.decide(older, newer, 5.0))
        assertEquals(1 to SourceRank.Step.CAPTURE, SourceRank.decide(newer, lidar, 5.0)) // an open end is the newest
        val other = SourceRank.Entry("z-other", "Elsewhere", "dtm", 1.0, "2025")
        assertEquals(-1 to SourceRank.Step.ID, SourceRank.decide(older, other, 5.0)) // another provider: the date is not read
    }

    @Test
    fun overridesMoveOnlyWhatTheyMust() {
        val e = listOf("a", "b", "c", "d").map { SourceRank.Entry(it, it, "dtm", 1.0, null) }
        val order = SourceRank.order(e, listOf(SourceRank.Override("c", "a", "test")), 1.0).map { it.id }
        assertEquals(listOf("b", "c", "a", "d"), order)
        assertFailsWith<IllegalStateException> {
            SourceRank.order(e, listOf(SourceRank.Override("c", "a", "x"), SourceRank.Override("a", "c", "y")), 1.0)
        }
    }

    // ---- the gate ----

    @Test
    fun theGateIsForFixedSourcesOnly() {
        val gated = registry.sources.filter { it.kind == SourceKind.DEM && SourceRank.gates(it.id) }.map { it.id }.toSet()
        assertEquals(setOf("copernicus", "3dep", "swissalti3d", "bev-als-dtm"), gated)
        for (id in listOf("3dep-1m", "kartverket-dtm", "hrdem", "linz-dem")) assertFalse(SourceRank.outside(id, -122.0, 46.7, -121.6, 46.9), id)
    }

    @Test
    fun theGateSkipsWhereNoMaskTouches() {
        // rainier: no Swiss or Austrian data; matterhorn and the Piz Buin border: both.
        assertTrue(SourceRank.outside("swissalti3d", -121.84, 46.81, -121.69, 46.90))
        assertTrue(SourceRank.outside("bev-als-dtm", -121.84, 46.81, -121.69, 46.90))
        assertFalse(SourceRank.outside("swissalti3d", 7.62, 45.95, 7.70, 46.00))
        assertFalse(SourceRank.outside("swissalti3d", 10.07, 46.82, 10.17, 46.87))
        assertFalse(SourceRank.outside("bev-als-dtm", 10.07, 46.82, 10.17, 46.87))
        assertFalse(SourceRank.outside("copernicus", 7.62, 45.95, 7.70, 46.00))
        // Open ocean in the South Pacific: no Copernicus tile; across the antimeridian at Taveuni: one.
        assertTrue(SourceRank.outside("copernicus", -140.2, -40.2, -140.0, -40.0))
        assertFalse(SourceRank.outside("copernicus", 179.8, -16.95, 180.2, -16.75))
        val was = SourceRank.gateOn
        try {
            SourceRank.gateOn = false
            assertFalse(SourceRank.outside("swissalti3d", -121.84, 46.81, -121.69, 46.90))
        } finally {
            SourceRank.gateOn = was
        }
    }

    @Test
    fun everyMaskHasADate() {
        val dates = SourceRank.footprintDates()
        assertTrue(dates.keys.containsAll(listOf("copernicus", "3dep", "swissalti3d", "bev", "kartverket", "hrdem", "linz")), "$dates")
        assertTrue(dates.values.all { Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(it) }, "$dates")
    }
}
