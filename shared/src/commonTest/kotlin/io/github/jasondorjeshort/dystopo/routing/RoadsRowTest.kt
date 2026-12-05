package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T444h (T434's rule, shared by the app's `RoadsRows.countryOf` and the want's import): a roads row is told by its id, the
 * country polygon's own at z7 alone, and its name, the country's; nothing else is one. Public places only (Switzerland,
 * the United States, Rainier).
 */
class RoadsRowTest {
    private val ch = Countries.byCode("CHE")!!
    private val row = RoadsLayer.roadsArea(ch)!!
    private val rainier = AreaOfInterest(AreaShape.Polygon(listOf(listOf(AreaPoint(46.70, -121.95), AreaPoint(46.70, -121.50), AreaPoint(47.00, -121.50), AreaPoint(47.00, -121.95)))), 8, 14, "Rainier")

    @Test
    fun aCountrysRowIsToldByItsIdAndName() {
        assertEquals("CHE", RoadsRow.countryOf(row.id, row, ch.name)?.code)
        assertEquals("CHE", RoadsRow.countryOf(row.id, row.copy(name = null), ch.name)?.code) // the record's name alone
        assertEquals("USA", Countries.byCode("USA")!!.let { us -> RoadsLayer.roadsArea(us)!!.let { RoadsRow.countryOf(it.id, it, us.name)?.code } })
        // As a record stores it (its ring at 7 decimals) and reads it back: the stored id still names the row.
        val stored = AreaOfInterest.parse(MiniJson.encode(row.json()))
        assertEquals("CHE", RoadsRow.countryOf(row.id, stored, ch.name)?.code)
    }

    @Test
    fun nothingElseIsARow() {
        // Another id, another name, another zoom: no row.
        assertNull(RoadsRow.countryOf("a0000000000000000", row, ch.name))
        assertNull(RoadsRow.countryOf(row.id, row.copy(name = "Swiss roads"), "Swiss roads"))
        assertNull(RoadsRow.countryOf(row.id, row.withZooms(7, 8), ch.name))
        // A "Main roads only" area over the user's shape, even named after a country, is no row.
        val roadsOnly = rainier.at(AreaDetail.ROADS)
        assertEquals(true, RoadsLayer.roadsOnly(roadsOnly))
        assertNull(RoadsRow.countryOf(roadsOnly.id, roadsOnly, ch.name))
        assertNull(RoadsRow.countryOf(roadsOnly.id, roadsOnly.copy(name = ch.name), ch.name))
        // A box at z7 alone is no row.
        val box = AreaOfInterest(AreaShape.Box(5.97, 45.83, 10.49, 47.81), 7, 7, ch.name)
        assertNull(RoadsRow.countryOf(box.id, box, ch.name))
    }
}
