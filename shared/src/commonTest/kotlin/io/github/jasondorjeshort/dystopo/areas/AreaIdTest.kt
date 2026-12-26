package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.math.round
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T573c: an area has the id before it is written that it has once it is read back. The line's and the rings' points are written to 1e-7
 * degrees and the id rounds to 1e-6: rounded once and rounded twice are not always the same.
 */
class AreaIdTest {
    private fun back(a: AreaOfInterest) = AreaOfInterest.parse(MiniJson.parseObject(MiniJson.encode(a.json())))

    /** The id as every release to v0.1.60 made it. */
    private fun earlier(a: AreaOfInterest): String {
        fun s(d: Double) = (round(d * 1e6) / 1e6).toString()
        val text = when (val g = a.shape) {
            is AreaShape.Box -> "box:" + listOf(g.west, g.south, g.east, g.north).joinToString(",") { s(it) }
            is AreaShape.Corridor -> "corridor:${s(g.bufferM)}:" + g.points.joinToString(";") { s(it.lat) + "," + s(it.lon) }
            is AreaShape.Polygon -> "polygon:${s(g.bufferM)}:" + g.rings.joinToString("|") { r -> r.joinToString(";") { s(it.lat) + "," + s(it.lon) } }
        } + ":${a.minZoom}-${a.maxZoom}" + (a.demMaxZoom?.let { ":dem$it" } ?: "")
        return "a" + Sha256.hex(text.encodeToByteArray()).take(16)
    }

    private val random = Random(573)
    private fun near(d: Double) = d + random.nextDouble(-0.3, 0.3)

    /** Somewhere around Rainier, or where the equator meets the first meridian: there a coordinate may round to -0.0. */
    private fun point(i: Int) = if (i % 5 == 0) AreaPoint(random.nextDouble(-2e-6, 2e-6), random.nextDouble(-2e-6, 2e-6)) else AreaPoint(near(46.85), near(-121.76))

    private fun shapes(n: Int): List<AreaOfInterest> = (0 until n).flatMap { i ->
        val c = point(i)
        val star = (0 until 3 + i % 9).map { k -> AreaPoint(c.lat + random.nextDouble(0.001, 0.2) + k, c.lon + random.nextDouble(0.001, 0.2) * k) }
        listOf(
            AreaOfInterest(AreaShape.Box(c.lon, c.lat, c.lon + random.nextDouble(0.01, 0.5), c.lat + random.nextDouble(0.01, 0.5)), 8, 14),
            AreaOfInterest.around(c, random.nextDouble(10.0, 20_000.0)),
            AreaOfInterest.around(c, random.nextDouble(20_001.0, 60_000.0)),
            AreaOfInterest(AreaShape.Corridor((0..i % 20).map { point(i) }, random.nextDouble(10.0, 2_000.0)), 8, 15).withZooms(8, 15, 13),
            AreaOfInterest(AreaShape.Polygon(listOf(star), random.nextDouble(0.0, 500.0)), 8, 15),
        )
    }

    @Test
    fun anAreaHasTheIdItIsReadBackWith() {
        val all = shapes(800)
        val other = all.filter { it.id != back(it).id }
        assertTrue(other.isEmpty(), "${other.size} of ${all.size} have another id once read back: ${other.groupingBy { it.kind }.eachCount()}")
    }

    /** The areas on the phones, the peers and the servers were read from their files: none of them gets another id. */
    @Test
    fun whatWasReadFromAFileKeepsItsId() {
        val read = shapes(800).map { back(it) }
        val other = read.filter { it.id != earlier(it) }
        assertTrue(other.isEmpty(), "${other.size} of ${read.size} have another id than before: ${other.groupingBy { it.kind }.eachCount()}")
        for (a in read) assertEquals(a.id, back(a).id)
    }

    /** A roads row is told by its country's id ([io.github.jasondorjeshort.dystopo.routing.RoadsRow]): it stays the same, or no older row would be one. */
    @Test
    fun aCountrysRowKeepsItsId() {
        val rows = Countries.all.mapNotNull { RoadsLayer.roadsArea(it) }
        assertTrue(rows.size > 200)
        for (a in rows) assertEquals(listOf(earlier(a), earlier(a)), listOf(a.id, back(a).id), a.name)
    }
}
