package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.geo.LambertAzimuthalEqualArea
import io.github.jasondorjeshort.dystopo.geo.LambertConformalConic
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.sources.Footprints
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.sources.elevation.AustriaSource
import io.github.jasondorjeshort.dystopo.sources.elevation.CanadaSource
import io.github.jasondorjeshort.dystopo.sources.elevation.NewZealandSource
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T446c: the growing sources' readers over synthetic catalogue fixtures (no network), [Shapes], and the shipped masks. */
class GrowingFootprintsTest {
    private fun tileOf(lon: Double, lat: Double, z: Int = 10) =
        floor(WebMercator.lonToX(lon, z)).toInt() to floor(WebMercator.latToY(lat, z)).toInt()

    private fun TileSet.holds(lon: Double, lat: Double) = tileOf(lon, lat).let { (x, y) -> contains(x, y) }

    private fun square(w: Double, s: Double, e: Double, n: Double): List<AreaPoint> =
        listOf(AreaPoint(s, w), AreaPoint(s, e), AreaPoint(n, e), AreaPoint(n, w), AreaPoint(s, w))

    /** A fake catalogue answering each URL from [answers] in order, recording what was asked. */
    private class Fake(private val answers: List<ByteArray>) : CatalogueHttp {
        val asked = ArrayList<String>()
        override fun get(url: String): ByteArray = answers[asked.size].also { asked += url }
    }

    @Test
    fun overlappingPolygonsStayInsideAndIntersectCuts() {
        val a = listOf(square(0.0, 0.0, 2.0, 2.0))
        val b = listOf(square(1.0, 1.0, 3.0, 3.0))
        val union = Shapes.union(listOf(a, b), 10)
        assertTrue(union.holds(1.5, 1.5), "the overlap's middle is inside")
        // Even-odd over both polygons' rings at once reads the overlap as a hole: the reason Shapes.union rasterises each alone.
        assertFalse(FootprintRaster.polygons(a + b, 10).holds(1.5, 1.5))
        val cut = Shapes.intersect(union, FootprintRaster.boxes(listOf(DegreeBox(0.0, 0.0, 1.0, 1.0)), 10))
        assertTrue(cut.holds(0.5, 0.5))
        assertFalse(cut.holds(2.5, 2.5))
        assertEquals(FootprintRaster.boxes(listOf(DegreeBox(0.0, 0.0, 1.0, 1.0)), 10).size, cut.size)
    }

    @Test
    fun theFixedRuleIsNinetyNinePercentOfTheCountry() {
        val austria = Shapes.countryMask(listOf("AUT"), 10)
        assertEquals("fixed", Shapes.countryShare(austria, listOf("AUT"))["lifecycleByRule"])
        assertEquals(1.0, Shapes.countryShare(austria.dilate(1), listOf("AUT"))["countryShare"])
        assertEquals("ongoing", Shapes.countryShare(TileSet(10), listOf("AUT"))["lifecycleByRule"])
        // Two tiles short of Austria's (about 160) is under 99 percent.
        val short = TileSet(10)
        var dropped = 0
        austria.forEachRow { y, x0, x1 -> for (x in x0..x1) if (dropped < 2) dropped++ else short.add(x, y) }
        val s = Shapes.countryShare(short, listOf("AUT"))
        assertTrue((s["countryShare"] as Double) < 0.99, "$s")
        assertEquals("ongoing", s["lifecycleByRule"])
    }

    @Test
    fun hrdemPagesByNextLinkAndBuildsTheGridSquaresInsideCanada() {
        // Garibaldi's tile of the 500 km grid, by the source's own rule.
        val p = LambertConformalConic.CANADA_ATLAS.forward(49.85, -123.0)
        val i = floor(p.easting / CanadaSource.TILE_METERS).toInt() + 6
        val j = floor(p.northing / CanadaSource.TILE_METERS).toInt() + 3
        val page1 = """{"type":"FeatureCollection","features":[{"id":"${i}_$j-mosaic-2m"},{"id":"synthetic"}],
            "links":[{"rel":"self","href":"x"},{"rel":"next","href":"https://example.org/items?token=2"}]}"""
        val page2 = """{"type":"FeatureCollection","features":[{"id":"${i}_$j-mosaic-2m"}],"links":[{"rel":"self","href":"y"}]}"""
        val http = Fake(listOf(page1.toByteArray(), page2.toByteArray()))
        val got = HrdemItems.fetch(http)
        assertEquals(listOf(HrdemItems.catalogue, "https://example.org/items?token=2"), http.asked)
        assertEquals(i to j, HrdemItems.tile("${i}_$j-mosaic-2m"))
        // The square's corners project back onto the grid.
        val sq = HrdemItems.square(i, j)
        val c = LambertConformalConic.CANADA_ATLAS.forward(sq[0].lat, sq[0].lon)
        assertTrue(abs(c.easting - (i - 6) * 500_000.0) < 0.01 && abs(c.northing - (j - 3) * 500_000.0) < 0.01, "$c")
        val built = HrdemItems.build(got.map { it.second }, 10)
        assertEquals(3, built.counts["items"])
        assertEquals(1, built.counts["gridTiles"])
        assertEquals(1, built.counts["skippedItems"])
        assertTrue(built.tiles.holds(-123.0, 49.85), "garibaldi")
        assertFalse(built.tiles.holds(-121.76, 46.85), "rainier: the grid square reaches it, Canada's outline does not")
        assertEquals("ongoing", built.counts["lifecycleByRule"])
    }

    @Test
    fun linzFindsTheNationalCollectionAndReadsSheetsByCode() {
        val root = """{"type":"Catalog","links":[{"rel":"self","href":"./catalog.json"},
            {"rel":"child","href":"./synthetic/region_2020/dem_1m/2193/collection.json"},
            {"rel":"child","href":"./${LinzSheets.NATIONAL}"}]}"""
        // Aoraki's sheet, by the source's own rule.
        val a = NewZealandSource.nztm(-43.595, 170.14)
        val sheet = NewZealandSource.sheetCode(a.easting, a.northing)!!
        val collection = """{"type":"Collection","links":[{"rel":"root","href":"../../../../catalog.json"},
            {"rel":"item","href":"./$sheet.json"},{"rel":"item","href":"./AS21.json"},{"rel":"item","href":"./notasheet.json"}]}"""
        val http = Fake(listOf(root.toByteArray(), collection.toByteArray()))
        val got = LinzSheets.fetch(http)
        assertEquals(listOf(LinzSheets.catalogue, "https://nz-elevation.s3.ap-southeast-2.amazonaws.com/${LinzSheets.NATIONAL}"), http.asked)
        // A sheet's rectangle is the inverse of the source's sheet code, and the inverse projection round-trips.
        for (code in listOf(sheet, "AS21", "CJ10", "BX15")) {
            val r = LinzSheets.rectangle(code)
            assertEquals(code, NewZealandSource.sheetCode((r[0] + r[2]) / 2, (r[1] + r[3]) / 2))
            val (lat, lon) = LinzSheets.nztmInverse(r[0], r[1])
            val back = NewZealandSource.nztm(lat, lon)
            assertTrue(abs(back.easting - r[0]) < 0.01 && abs(back.northing - r[1]) < 0.01, "$code: $back")
        }
        val built = LinzSheets.build(got.map { it.second }, 10)
        assertEquals(2, built.counts["sheets"])
        assertEquals(1, built.counts["skippedItems"])
        assertTrue(built.tiles.holds(170.14, -43.595), "aoraki")
        assertEquals("ongoing", built.counts["lifecycleByRule"])
    }

    private fun feed(edition: String, tiles: Map<Int, IntRange>) = buildString {
        append("<?xml version=\"1.0\"?><feed xmlns=\"http://www.w3.org/2005/Atom\"><title>synthetic</title>")
        for ((n, es) in tiles) for (e in es) {
            append("<entry><title>ALS DTM CRS3035RES50000mN${n * 50_000}E${e * 50_000} Höhenraster 1m Stichtag ")
            append("${edition.substring(6, 8)}.${edition.substring(4, 6)}.${edition.substring(0, 4)}</title></entry>")
        }
        append("</feed>")
    }

    @Test
    fun bevTakesTheEditionTheSourceReadsAndCoversAustria() {
        val xml = feed("20990915", AustriaSource.TILES) + feed("20210915", AustriaSource.TILES)
        val built = BevAtomGrid.build(listOf(xml.toByteArray()), 10)
        assertEquals("20990915", built.counts["edition"])
        assertEquals(55, built.counts["gridTiles"])
        assertEquals(1.0, built.counts["countryShare"])
        assertEquals("fixed", built.counts["lifecycleByRule"])
        val sq = BevAtomGrid.square(52, 86)
        val c = LambertAzimuthalEqualArea.EUROPE.forward(sq[0].lat, sq[0].lon)
        assertTrue(abs(c.easting - 86 * 50_000.0) < 0.01 && abs(c.northing - 52 * 50_000.0) < 0.01, "$c")
        assertTrue(built.tiles.holds(12.6947, 47.0742), "grossglockner")
        assertFalse(built.tiles.holds(7.6586, 45.9763), "matterhorn")
        // Only a GHA edition (before 2022): nothing the source would read.
        assertFailsWith<IllegalStateException> { BevAtomGrid.build(listOf(feed("20210915", AustriaSource.TILES).toByteArray()), 10) }
    }

    private fun gz(text: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun ring(w: Double, s: Double, e: Double, n: Double) = "[[$w,$s],[$e,$s],[$e,$n],[$w,$n],[$w,$s]]"

    private fun features(vararg f: String) = """{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"EPSG:4326"}},"features":[${f.joinToString(",")}]}"""

    private fun feature(id: Int, geometry: String) = """{"type":"Feature","geometry":$geometry,"properties":{"OBJECTID":$id,"AARSTALL":2020}}"""

    @Test
    fun kartverketPagesJoinsOverlappingProjectsAndFallsBackToTheOutline() {
        // Paging: a full page asks for the next, a short one ends.
        val full = features(*Array(KartverketProjects.PAGE) { feature(it, """{"type":"Polygon","coordinates":[${ring(8.0, 61.0, 8.1, 61.1)}]}""") })
        val http = Fake(listOf(gz(full), gz(features())))
        assertEquals(2, KartverketProjects.fetch(http).size)
        assertEquals(listOf("startIndex=0", "startIndex=${KartverketProjects.PAGE}"), http.asked.map { it.substringAfterLast('&') })
        // Two overlapping projects (one a MultiPolygon), a duplicate across pages, a plain (not gzipped) page.
        val p1 = features(
            feature(1, """{"type":"Polygon","coordinates":[${ring(7.0, 61.0, 9.0, 62.0)}]}"""),
            feature(2, """{"type":"MultiPolygon","coordinates":[[${ring(8.0, 61.5, 10.0, 62.5)}],[${ring(5.5, 60.0, 6.0, 60.3)}]]}"""),
        )
        val p2 = features(feature(2, """{"type":"Polygon","coordinates":[${ring(8.0, 61.5, 10.0, 62.5)}]}"""))
        val built = KartverketProjects.build(listOf(gz(p1), p2.toByteArray()), 10)
        assertEquals(2, built.counts["projects"])
        assertEquals(3, built.counts["polygons"])
        assertEquals(1, built.counts["duplicates"])
        assertEquals(false, built.counts["fallback"])
        assertTrue(built.tiles.holds(8.3125, 61.6364), "galdhopiggen, in both projects")
        assertFalse(built.tiles.holds(15.6, 78.2), "svalbard: no project")
        // Degrees in the wrong axis order are refused rather than drawn in the sea.
        val swapped = features(feature(3, """{"type":"Polygon","coordinates":[[[61.0,8.0],[61.0,8.1],[61.1,8.1],[61.0,8.0]]]}"""))
        assertFailsWith<IllegalArgumentException> { KartverketProjects.build(listOf(gz(swapped)), 10) }
        // No project at all: Norway's outline grown by a tile.
        val fallback = KartverketProjects.build(listOf(gz(features())), 10)
        assertEquals(true, fallback.counts["fallback"])
        assertEquals(1.0, fallback.counts["countryShare"])
    }

    /** The shipped masks of the growing sources, against the registry's lifecycle and the edges that must hold. */
    @Test
    fun shippedMasksAgreeWithTheRegistryLifecycleByTheRule() {
        val countries = mapOf(
            "3dep" to listOf("USA"), "swissalti3d" to listOf("CHE", "LIE"), "bev" to BevAtomGrid.COUNTRY,
            "kartverket" to KartverketProjects.COUNTRY, "hrdem" to HrdemItems.COUNTRY, "linz" to LinzSheets.COUNTRY,
        )
        for ((mask, codes) in countries) {
            val f = Footprints.byId(mask) ?: error("no shipped mask $mask")
            val rule = Shapes.countryShare(f.tiles, codes)["lifecycleByRule"]
            val sources = SourceRegistry.builtIn.sources.filter { s -> s.dem?.products.orEmpty().any { it.footprint == mask } }
            assertTrue(sources.isNotEmpty(), "$mask is named by a registry entry")
            for (s in sources) assertEquals(rule, s.dem!!.lifecycle, "${s.id}: lifecycle by the 99 percent rule over $codes")
        }
        // A source with no mask cannot be fixed.
        for (s in SourceRegistry.builtIn.sources) {
            val d = s.dem ?: continue
            if (d.products.all { it.footprint == null }) assertEquals("ongoing", d.lifecycle, s.id)
        }
        // bev is fixed, so its mask gates: it holds every vertex of Austria's outline (the data follows the border) and grossglockner.
        val bev = Footprints.byId("bev")!!
        for (r in Countries.byCode("AUT")!!.rings) for (p in r) assertTrue(bev.covers(p.lon, p.lat), "Austria's outline at ${p.lat}, ${p.lon}")
        for ((lon, lat) in listOf(12.65 to 47.05, 12.74 to 47.1)) assertTrue(bev.covers(lon, lat), "grossglockner's box corner")
        assertTrue(Footprints.byId("kartverket")!!.covers(8.3125, 61.6364), "galdhopiggen")
        assertTrue(Footprints.byId("hrdem")!!.covers(-123.0047, 49.8506), "garibaldi")
        assertTrue(Footprints.byId("linz")!!.covers(170.1418, -43.595), "aoraki")
    }
}
