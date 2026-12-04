package io.github.jasondorjeshort.dystopo.boundaries

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T447: the bundled named regions (`regions.txt`, written by `devtool footprints --regions`). */
class RegionsTest {
    private val all = Regions.all

    private fun tileOf(lon: Double, lat: Double, z: Int): Pair<Int, Int> {
        val n = (1 shl z) - 1
        return floor(WebMercator.lonToX(lon, z)).toInt().coerceIn(0, n) to floor(WebMercator.latToY(lat, z)).toInt().coerceIn(0, n)
    }

    @Test
    fun theFileHoldsTheStatesWithinBothBudgets() {
        assertTrue(all.size > 1000, "${all.size} regions")
        assertEquals(all.size, all.map { it.id.uppercase() }.toSet().size, "ids are unique")
        assertEquals(Regions.header("regions"), all.size.toString())
        assertEquals(Regions.header("countries"), all.map { it.country }.toSet().size.toString())
        assertTrue(Regions.thresholdKm2 >= 300_000.0, "threshold ${Regions.thresholdKm2}")
        assertTrue(Regions.z in 10..11 && Regions.bufferTiles == 1, "z${Regions.z}, buffer ${Regions.bufferTiles}")
        // The two budgets, counted apart: a line's last field is its mask; everything else, header included, is outline.
        var mask = 0
        var total = 0
        for (line in RegionsData.TEXT.split('\n')) {
            total += line.encodeToByteArray().size + 1
            if (line.isNotEmpty() && !line.startsWith("#")) mask += line.substring(line.lastIndexOf('\t') + 1).encodeToByteArray().size
        }
        assertTrue(mask <= 400_000, "masks $mask bytes")
        assertTrue(total - mask <= 400_000 + 1, "outlines ${total - mask} bytes")
        for (r in all) {
            assertNotNull(Countries.byCode(r.country), "${r.id}: country ${r.country} is bundled")
            assertTrue(r.name.isNotBlank() && r.type.isNotBlank(), r.id)
            assertTrue(r.rings.isNotEmpty() && r.mask.tiles.size > 0, "${r.id} has an outline and a mask")
            for (ring in r.rings) {
                assertTrue(ring.size >= 4 && ring.first() == ring.last(), "${r.id}: a ring is closed")
                for (i in 1 until ring.size) assertTrue(abs(ring[i].lon - ring[i - 1].lon) <= 180.0, "${r.id}: a ring crosses 180")
            }
        }
    }

    @Test
    fun washingtonIsFoundByNameAndById() {
        val found = Regions.find("washington")
        assertEquals("US-WA", found.first().id)
        val wa = Regions.byId("us-wa")
        assertNotNull(wa)
        assertEquals("Washington", wa.name)
        assertEquals("USA", wa.country)
        assertEquals("State", wa.type)
        assertTrue(wa in Regions.ofCountry("usa"), "ofCountry reads ISO codes through Countries")
        assertEquals(1, wa.parts.size)
        assertTrue(Regions.find("Texas").any { it.id == "US-TX" })
        assertTrue(Regions.find("").isEmpty())
        assertNull(Regions.byId("XX-NOPE"))
    }

    @Test
    fun washingtonsMaskCoversItsOutlineWithTheBuffer() {
        val wa = Regions.byId("US-WA")!!
        val m = wa.mask
        val z = m.z
        val b = Regions.bufferTiles
        for (ring in wa.rings) {
            // Every vertex is one of Natural Earth's, so its tile and the buffer around it are in the mask.
            for (p in ring) {
                val (x, y) = tileOf(p.lon, p.lat, z)
                for (dx in -b..b) for (dy in -b..b) assertTrue(m.tiles.contains(x + dx, y + dy), "tile ${x + dx},${y + dy} near $p")
            }
            // Every point along the simplified edges is inside too.
            for (i in 1 until ring.size) for (k in 0..20) {
                val lon = ring[i - 1].lon + (ring[i].lon - ring[i - 1].lon) * k / 20
                val lat = ring[i - 1].lat + (ring[i].lat - ring[i - 1].lat) * k / 20
                assertTrue(m.covers(lon, lat), "edge point $lon,$lat")
            }
        }
        // Seattle in, Boise out.
        assertTrue(m.covers(-122.33, 47.61))
        assertTrue(!m.covers(-116.2, 43.6))
        // The buffer reaches past the state: a tile north of the border at 49 N, inside Canada.
        val (x, y) = tileOf(-120.0, 48.9, z)
        assertTrue(m.tiles.contains(x, y - 1))
    }

    @Test
    fun chukotkaAcrossTheAntimeridianIsTwoParts() {
        val chu = Regions.byId("RU-CHU")
        assertNotNull(chu)
        assertTrue(chu.crossesAntimeridian)
        assertEquals(2, chu.parts.size)
        val (east, west) = chu.parts
        assertTrue(east.west > 0 && east.east == 180.0, "the first part ends at 180: $east")
        assertTrue(west.west == -180.0 && west.east < 0, "the second starts at -180: $west")
        // One id, one mask, whose tiles lie at both ends of the x range.
        val n = (1 shl chu.mask.z) - 1
        var atWest = false
        var atEast = false
        chu.mask.tiles.forEachRow { _, x0, x1 -> if (x0 == 0) atWest = true; if (x1 == n) atEast = true }
        assertTrue(atWest && atEast)
        for (part in chu.parts) {
            val inPart = chu.rings.filter { r -> r.all { it.lon in part.west..part.east } }
            assertTrue(inPart.isNotEmpty() && inPart.all { r -> r.all { chu.mask.covers(it.lon, it.lat) } }, "the mask holds the part $part")
        }
        // Alaska's Aleutians reach past 180 too; Antarctica's ring runs round the pole and is one part.
        assertEquals(2, Regions.byId("US-AK")!!.parts.size)
    }

    @Test
    fun aLineRoundTripsAndPartsFollowTheWidestGap() {
        val ring = listOf(AreaPoint(46.0, -122.0), AreaPoint(46.0, -121.0), AreaPoint(47.0, -121.0), AreaPoint(46.0, -122.0))
        val tiles = TileSet(10).apply { addRow(300, 160, 163); addRow(301, 160, 162); addRow(302, 170, 171) }
        val text = "# format: 1\n# z: 10\n# ringScale: 1000\n" + Regions.line("XX-A", "USA", "A", "State", listOf(ring), tiles) + "\n"
        val r = Regions.parse(text).single()
        assertEquals(ring, r.rings.single())
        assertEquals(tiles.rows(), r.mask.tiles.rows())
        assertFailsWith<IllegalArgumentException> { Regions.parse("# format: 2\n# z: 10\n") }
        // Two rings either side of 180 are two parts; a ring running round the pole is one.
        val e = listOf(AreaPoint(60.0, 170.0), AreaPoint(60.0, 180.0), AreaPoint(61.0, 180.0), AreaPoint(60.0, 170.0))
        val w = listOf(AreaPoint(60.0, -180.0), AreaPoint(60.0, -175.0), AreaPoint(61.0, -180.0), AreaPoint(60.0, -180.0))
        assertEquals(listOf(RegionPart(170.0, 60.0, 180.0, 61.0), RegionPart(-180.0, 60.0, -175.0, 61.0)), Regions.parts(listOf(w, e)))
        val pole = listOf(AreaPoint(-70.0, -180.0), AreaPoint(-70.0, 0.0), AreaPoint(-70.0, 180.0), AreaPoint(-90.0, 180.0), AreaPoint(-90.0, -180.0), AreaPoint(-70.0, -180.0))
        assertEquals(1, Regions.parts(listOf(pole)).size)
        assertEquals(1, Regions.parts(listOf(ring)).size)
    }
}
