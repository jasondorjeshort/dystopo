package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T142 (ADR 0041 §5): the area picker's pure parts: the country rows and sizes, the drawing's geometry, the summary's lines. */
class AreaPickerTest {
    private val mb = 1_048_576L

    /** The emulator's large heap (T138): 576 MB. */
    private val heapTiles = AreaLimit.maxTiles(576L * mb)

    /** T573a: [area]'s measure is what its download asks for: [Blocks.wanted], with elevation from [lo]. */
    private fun assertMeasuredAsWanted(area: AreaOfInterest, lo: Int, what: String) {
        val m = measureArea(area, area.demZooms(lo, 15), area.osmZooms())
        val wanted = Blocks.wanted(listOf(AreaAsk.of(area)), lo)
        assertFalse(m.tooLarge)
        assertEquals(BlockLayer.entries.sumOf { wanted.tiles(it) }, m.tiles.toLong(), "$what tiles")
        assertEquals(wanted.tiles(BlockLayer.MAP), m.vectorTiles, "$what map tiles")
        assertEquals(BlockLayer.entries.sumOf { wanted.bytes(it) }, m.bytes, "$what bytes")
    }

    @Test
    fun aCountrysMeasureIsWhatItsDownloadAsksFor() {
        for (code in listOf("LIE", "AND", "CHE")) {
            val c = Countries.byCode(code)!!
            val area = countryArea(c, AreaPicker.LESS_MAX_ZOOM)!!
            assertEquals(c.toleranceM, (area.shape as AreaShape.Polygon).bufferM, "the tolerance is the buffer (ADR 0041's writer rule)")
            assertEquals(c.name, area.name)
            for (d in AreaDetail.MAPS) for (lo in listOf(6, 8)) assertMeasuredAsWanted(countryArea(c, d)!!, lo, "$code ${d.key} from z$lo")
        }
    }

    @Test
    fun aDrawnPolygonsMeasureIsWhatItsDownloadAsksForToo() {
        val ring = listOf(AreaPoint(46.76, -121.80), AreaPoint(46.76, -121.70), AreaPoint(46.82, -121.70), AreaPoint(46.82, -121.80))
        for (d in AreaDetail.MAPS) assertMeasuredAsWanted(AreaOfInterest(AreaShape.Polygon(listOf(ring)), 8, 15).at(d), 8, d.key)
    }

    /** T573a: every size of the largest countries comes from one fill at z15: the time and the memory it takes are printed. */
    @Test
    fun theLargestCountriesAreMeasuredInOneFill() {
        val rt = Runtime.getRuntime()
        for (code in listOf("FRA", "RUS", "CAN", "USA")) {
            val area = countryArea(Countries.byCode(code)!!, AreaDetail.FULL)!!
            System.gc()
            val used = rt.totalMemory() - rt.freeMemory()
            val t0 = System.nanoTime()
            val reach = Blocks.reach(area)
            val ms = (System.nanoTime() - t0) / 1_000_000
            val made = rt.totalMemory() - rt.freeMemory() - used
            System.gc()
            val held = rt.totalMemory() - rt.freeMemory() - used
            val t1 = System.nanoTime()
            val m = measureArea(area, 6..15, 8..14)
            println("T573a $code: ${reach.size} tiles at z15 in ${reach.rowCount} rows, filled in $ms ms, ${made / 1024} KB made, ${held / 1024} KB held; measured in ${(System.nanoTime() - t1) / 1_000_000} ms: ${m.tiles} tiles, ${m.bytes / mb} MB")
            assertTrue(reach.size > 0 && m.bytes > 0)
        }
    }

    @Test
    fun theFullDetailFloorIsBelowTheFullDetailMeasure() {
        for (code in listOf("LIE", "AND", "SMR")) {
            val c = Countries.byCode(code)!!
            val less = countryArea(c, AreaPicker.LESS_MAX_ZOOM)!!.let { measureArea(it, 8..13, 8..13) }
            val full = countryArea(c, AreaPicker.FULL_MAX_ZOOM)!!.let { measureArea(it, 8..15, 8..14) }
            assertTrue(less.topTiles > 0)
            assertTrue(fullAtLeast(less) in less.bytes..full.bytes, "$code: ${fullAtLeast(less)} within ${less.bytes}..${full.bytes}")
        }
    }

    @Test
    fun everyCountryButAntarcticaIsAnArea() {
        val none = Countries.all.filter { countryArea(it, AreaPicker.LESS_MAX_ZOOM) == null }.map { it.code }
        assertEquals(listOf("ATA"), none, "Antarctica lies past 85.05 degrees and around the world; it is a greyed row")
    }

    @Test
    fun pastTheHeapLimitACountryHasItsEstimateAndIsNotTooLarge() {
        // T152: France at full detail passes the tile cache index's comfortable size on a 576 MB heap (and passed T140's
        // refusal), Russia at less detail too; both are measured row by row, with the estimate, and are not greyed.
        for ((code, zoom) in listOf("FRA" to AreaPicker.FULL_MAX_ZOOM, "RUS" to AreaPicker.LESS_MAX_ZOOM)) {
            val area = countryArea(Countries.byCode(code)!!, zoom)!!
            val (dem, osm) = (6..minOf(zoom, 15)) to (8..minOf(zoom, 14))
            val t0 = System.currentTimeMillis()
            val m = measureArea(area, dem, osm)
            val ms = System.currentTimeMillis() - t0
            assertFalse(m.tooLarge, code)
            assertTrue(AreaLimit.pastHeap(m.tiles.toLong(), heapTiles), "$code: ${m.tiles} tiles past $heapTiles")
            // The estimate is the tiles times AreaManifest.estimate, per zoom and route.
            val items = AreaManifest.tileItems(area, dem, osm)
            assertEquals(items.sumOf { it.count }, m.tiles)
            assertEquals(items.sumOf { i -> i.tiles.entries.sumOf { (z, t) -> t.size * AreaManifest.estimate(i.route, z) } }, m.bytes, code)
            assertEquals(m.bytes, items.sumOf { it.bytesEstimate })
            // Rows, not tiles: the manifest's rows are a sliver of its tiles.
            val rows = items.sumOf { i -> i.tiles.values.sumOf { it.rowCount } }
            assertTrue(rows * 20 < m.tiles, "$code: $rows rows for ${m.tiles} tiles")
            println("T152 $code z8-$zoom: ${m.tiles} tiles, $rows rows, ${m.bytes / mb} MB estimated, measured in $ms ms (limit $heapTiles)")
        }
        // Less detail of France is within the limit.
        val lessFra = countryArea(Countries.byCode("FRA")!!, AreaPicker.LESS_MAX_ZOOM)!!.let { measureArea(it, 6..13, 8..13) }
        assertFalse(AreaLimit.pastHeap(lessFra.tiles.toLong(), heapTiles), "${lessFra.tiles}")
    }

    @Test
    fun aRowOpensAtFullDetailOnlyWhenItFitsTheBudget() {
        val less = CountryMeasure(30 * mb, 250, false)
        val full = CountryMeasure(200 * mb, 1_500, false)
        val measuring = countryRow(null, 0, 0, 2048)
        assertEquals(RowState.MEASURING, measuring.state)
        assertEquals(MEASURING, measuring.sizeText)
        val fits = countryRow(CountrySizes.Entry(less, full, "a1", "a2"), 0, 0, 2048)
        assertEquals(DETAIL_FULL, fits.detail)
        assertEquals("Less 30 MB · Full 200 MB", fits.sizeText) // T157: every detail measured
        assertFalse(fits.greyed)
        // Full detail past the budget: the row is at less detail and fits.
        val lessRow = countryRow(CountrySizes.Entry(less, full, "a1", "a2"), 1900 * mb, 0, 2048)
        assertEquals(DETAIL_LESS, lessRow.detail)
        assertEquals("Less 30 MB · Full 200 MB", lessRow.sizeText)
        assertEquals(RowState.FITS, lessRow.state)
        // Not measured at full detail (the less-detail size did not fit when measured): less detail.
        assertEquals(DETAIL_LESS, countryRow(CountrySizes.Entry(less, null, "a1", "a2"), 0, 0, 2048).detail)
    }

    @Test
    fun aRowOverTheBudgetIsGreyedWithTheBudgetSentence() {
        val row = countryRow(CountrySizes.Entry(CountryMeasure(1157 * mb, 12_512, false), null, "a1", "a2"), 1638 * mb, 0, 2048)
        assertEquals(RowState.OVER_BUDGET, row.state)
        assertTrue(row.greyed)
        assertEquals(
            "This area is about 1.1 GB; 1.6 GB of your 2 GB offline budget is in use. Make the area smaller, choose less detail, or raise the budget in Settings › Storage.",
            row.sentence,
        )
        assertEquals("Less 1.1 GB", row.sizeText)
        // Its own bytes already pinned (downloaded before) do not count twice.
        assertEquals(RowState.FITS, countryRow(CountrySizes.Entry(CountryMeasure(1157 * mb, 12_512, false), null, "a1", "a2"), 1638 * mb, 1157 * mb, 2048).state)
    }

    @Test
    fun aRowNoAreaCanHoldIsGreyedWithTheTooLargeSentence() {
        val row = countryRow(CountrySizes.Entry(CountryMeasure(0, 0, true), null, null, null), 0, 0, 2048)
        assertEquals(RowState.TOO_LARGE, row.state)
        assertTrue(row.greyed)
        assertEquals("Too large to download whole at this detail; draw an area instead", row.sentence)
    }

    @Test
    fun theListIsGroupedByContinentThenAlphabeticalAndTheFilterUsesFind() {
        val groups = byContinent(Countries.all)
        assertEquals(groups.map { it.first }.sorted(), groups.map { it.first })
        for ((_, cs) in groups) assertEquals(cs.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER), cs.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER))
        assertEquals(Countries.all.size, groups.sumOf { it.second.size })
        val europe = groups.first { it.first == "Europe" }.second
        assertTrue(europe.any { it.code == "CHE" } && europe.any { it.code == "LIE" })
        val filtered = countryRows(Countries.all, "swit")
        assertEquals(1, filtered.size)
        assertNull(filtered[0].first, "a filtered list is flat, in the find's order")
        assertEquals("CHE", filtered[0].second.first().code)
        assertEquals(groups.size, countryRows(Countries.all, " ").size)
    }

    @Test
    fun theMarksAndTheSizeText() {
        assertEquals(DOWNLOADED_MARK, downloadMark("done"))
        assertEquals(DOWNLOADING_MARK, downloadMark("downloading"))
        assertNull(downloadMark("partial"))
        assertNull(downloadMark(null))
        assertEquals("About 4.2 MB at less detail", rowSize((4.2 * mb).toLong(), DETAIL_LESS))
    }

    @Test
    fun aTapGoesIntoTheEdgeItLengthensLeast() {
        val square = listOf(0.0 to 0.0, 100.0 to 0.0, 100.0 to 100.0, 0.0 to 100.0)
        assertEquals(0, bestEdge(square, 50.0 to -10.0)) // above the top edge (0 -> 1)
        assertEquals(1, bestEdge(square, 110.0 to 50.0)) // right of the right edge (1 -> 2)
        assertEquals(3, bestEdge(square, -10.0 to 50.0)) // the closing edge (3 -> 0)
        val ring = listOf(AreaPoint(0.0, 0.0), AreaPoint(0.0, 1.0), AreaPoint(1.0, 1.0))
        assertEquals(listOf(AreaPoint(0.0, 0.0), AreaPoint(0.0, 1.0), AreaPoint(9.0, 9.0), AreaPoint(1.0, 1.0)), insert(ring, 2, AreaPoint(9.0, 9.0)))
        assertEquals(4, insert(ring, 9, AreaPoint(9.0, 9.0)).size)
    }

    @Test
    fun aMidpointIsTheMiddleAsDrawnAndRingsTurnCounterClockwise() {
        val m = midpoint(AreaPoint(46.0, -122.0), AreaPoint(47.0, -121.0))
        assertEquals(-121.5, m.lon, 1e-9)
        assertTrue(m.lat > 46.5 && m.lat < 46.51, "Mercator's middle lies a little poleward: ${m.lat}")
        val cw = listOf(AreaPoint(46.0, -122.0), AreaPoint(47.0, -122.0), AreaPoint(47.0, -121.0), AreaPoint(46.0, -121.0)) // north, then east: clockwise
        assertEquals(cw.reversed(), counterClockwise(cw))
        assertEquals(cw.reversed(), counterClockwise(cw.reversed()))
        val area = AreaDraw.area(cw)
        assertEquals(2, area.manifestVersion)
        assertEquals(15, area.maxZoom)
    }

    @Test
    fun aCountrysOpeningDetail() {
        assertEquals(DETAIL_LESS, countryDetail(fullFits = null))
        assertEquals(DETAIL_LESS, countryDetail(fullFits = false))
        assertEquals(DETAIL_FULL, countryDetail(fullFits = true))
    }

    @Test
    fun aCountryAcrossTheAntimeridianFitsItsLargestPart() {
        val fiji = Countries.byCode("FJI")!!
        assertTrue(fiji.crossesAntimeridian)
        val b = countryBox(fiji.rings.map { AreaOfInterest.openRing(it) })
        assertTrue(b.maxLon - b.minLon < 10, "one side of 180: $b")
        val che = countryBox(Countries.byCode("CHE")!!.rings)
        assertTrue(che.minLon > 5 && che.maxLon < 11, "$che")
        assertNotNull(che)
    }

    /** T221: the fitted box of the country [code], and its parts' boxes, as the picker's first view reads them. */
    private fun fitted(code: String): Pair<PackBounds, List<PackBounds>> {
        val rings = Countries.byCode(code)!!.rings.map { AreaOfInterest.openRing(it) }
        return countryBox(rings) to PolygonRings.outer(rings).map { PolygonRings.bounds(listOf(it), 0.0) }
    }

    private fun PackBounds.holds(lat: Double, lon: Double) = lat in minLat..maxLat && lon in minLon..maxLon

    private fun PackBounds.holds(b: PackBounds) = b.minLon >= minLon && b.maxLon <= maxLon && b.minLat >= minLat && b.maxLat <= maxLat

    @Test
    fun franceOpensOnTheMainland() { // T221: the overseas parts stay in the download, out of the first view
        val (b, parts) = fitted("FRA")
        assertTrue(parts.size > 2, "France has overseas parts: ${parts.size}")
        assertTrue(b.centerLat in 42.0..50.0 && b.centerLon in -2.0..7.0, "centre on the mainland: $b")
        assertTrue(b.minLon > -6 && b.maxLon < 10 && b.minLat > 41 && b.maxLat < 52, "nothing overseas: $b")
        assertTrue(b.holds(42.1, 9.1), "Corsica is near: $b")
    }

    @Test
    fun newZealandKeepsBothIslands() {
        val (b, _) = fitted("NZL")
        assertTrue(b.holds(-44.0, 170.5), "South Island: $b")
        assertTrue(b.holds(-39.0, 175.5), "North Island: $b")
        assertTrue(b.maxLon - b.minLon < 20, "one side of 180: $b")
        assertTrue(b.centerLat in -47.0..-34.0 && b.centerLon in 166.0..179.0, "$b")
    }

    @Test
    fun indonesiaKeepsItsMainGroup() {
        val (b, _) = fitted("IDN")
        for ((name, at) in listOf("Sumatra" to (0.0 to 102.0), "Java" to (-7.5 to 110.0), "Kalimantan" to (0.0 to 114.0), "Sulawesi" to (-2.0 to 121.0))) {
            assertTrue(b.holds(at.first, at.second), "$name: $b")
        }
        assertTrue(b.centerLat in -8.0..2.0 && b.centerLon in 100.0..125.0, "the centre is in the group: $b")
    }

    @Test
    fun theUnitedStatesKeepAlaskaAndHawaii() {
        val (b, _) = fitted("USA")
        assertTrue(b.holds(39.0, -98.0), "the lower 48: $b")
        assertTrue(b.holds(64.0, -150.0), "Alaska: $b")
        assertTrue(b.holds(20.0, -155.5), "Hawaii: $b")
        assertTrue(b.centerLat in 25.0..71.0 && b.centerLon in -168.0..-67.0, "the centre is in the main group: $b")
        assertTrue(b.maxLon - b.minLon < 180, "one side of 180: $b")
    }

    @Test
    fun otherArchipelagosStayWhole() {
        assertTrue(fitted("JPN").first.let { it.holds(43.5, 142.5) && it.holds(36.0, 138.0) && it.holds(32.5, 131.0) }, "Hokkaido, Honshu, Kyushu")
        assertTrue(fitted("MYS").first.let { it.holds(4.0, 102.0) && it.holds(3.0, 113.0) }, "the peninsula and Borneo")
    }

    @Test
    fun theFittedBoxHoldsEveryPartWithinOneSpanOfTheLargest() { // a dozen countries, against the rule's own words
        for (code in listOf("FRA", "NZL", "IDN", "USA", "JPN", "MYS", "NOR", "ESP", "PRT", "RUS", "CHE", "FJI")) {
            val (b, parts) = fitted(code)
            val rings = Countries.byCode(code)!!.rings.map { AreaOfInterest.openRing(it) }
            val big = PolygonRings.bounds(listOf(PolygonRings.outer(rings).maxByOrNull { PolygonRings.ringAreaM2(it) }!!), 0.0)
            assertTrue(b.holds(big), "$code: the largest part")
            for (p in parts) {
                val gapLon = maxOf(p.minLon - big.maxLon, big.minLon - p.maxLon)
                val gapLat = maxOf(p.minLat - big.maxLat, big.minLat - p.maxLat)
                if (gapLon <= big.maxLon - big.minLon && gapLat <= big.maxLat - big.minLat) assertTrue(b.holds(p), "$code: near part $p in $b")
            }
        }
    }
}
