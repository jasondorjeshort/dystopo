package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T449 (ADR 0075): "Main roads only" in the area picker, its words, and how a record at that level relates to T434's rows. */
class RoadsDetailTest {
    private val mb = 1024L * 1024L
    private val disc = AreaOfInterest.around(AreaPoint(46.786, -121.735), 5000.0, name = "Around Paradise")

    private fun plan(a: AreaOfInterest, bytes: Long) = AreaDownload.Plan(
        a, AreaManifest(a.id, "x", a, AreaManifest.STATUS_READY, listOf(TilesItem("osm", "pbf", "", emptyMap(), bytes))), "phone", 0, 0, 2048,
    )

    @Test
    fun theWords() {
        assertEquals("Main roads only", detailTitle(AreaDetail.ROADS))
        assertTrue(detailChoiceLine(AreaDetail.ROADS, 2 * mb).startsWith("Main roads only (about "))
        assertEquals("Main roads only", detailChoiceLine(AreaDetail.ROADS, null))
        assertEquals("About 1.2 MB (12 tiles) of main roads only", sizeLine(1258291, 12, 7, 7))
        assertEquals("Main roads only", detailLabel(disc.at(AreaDetail.ROADS)), "not Low detail")
        assertEquals(AreaDetail.ROADS.key, DETAIL_ROADS)
        assertEquals(listOf("full", "medium", "less", "roads"), PICKER_DETAILS)
        assertEquals(DETAILS, AreaDetail.MAPS.map { it.key }, "the Detail sheet's and a country row's details stay three")
    }

    @Test
    fun theCardListsRoadsBelowLessAndShowsItsHint() {
        val s = AreaPicker.Summary(
            1, plan(disc, 170 * mb), plan(disc.at(AreaDetail.LESS), 30 * mb), false, null,
            medium = plan(disc.at(AreaDetail.MEDIUM), 45 * mb), roads = plan(disc.at(AreaDetail.ROADS), 100_000),
        )
        assertEquals(listOf(DETAIL_MEDIUM, DETAIL_LESS, DETAIL_ROADS), alternativeLines(DETAIL_FULL, s).map { it.first })
        assertEquals(listOf(DETAIL_FULL, DETAIL_LESS, DETAIL_ROADS), alternativeLines(DETAIL_MEDIUM, s).map { it.first })
        assertEquals(listOf(DETAIL_MEDIUM, DETAIL_FULL, DETAIL_ROADS), alternativeLines(DETAIL_LESS, s).map { it.first })
        assertEquals(listOf(DETAIL_LESS, DETAIL_MEDIUM, DETAIL_FULL), alternativeLines(DETAIL_ROADS, s).map { it.first }, "shown, the others from Less up")
        assertTrue(alternativeLines(DETAIL_FULL, s).last().second.startsWith("Main roads only (about "), alternativeLines(DETAIL_FULL, s).toString())
        assertEquals(s.roads, s.plan(DETAIL_ROADS))
        // Without its plan (a summary of before), no Roads line, and none while the deeper details are measured.
        val old = AreaPicker.Summary(1, null, plan(disc.at(AreaDetail.LESS), 30 * mb), true, null)
        assertEquals(listOf(DETAIL_MEDIUM, DETAIL_FULL), alternativeLines(DETAIL_LESS, old).map { it.first })
        // Never the default.
        assertEquals(DETAIL_LESS, defaultDetail(country = true, fullFits = false, mediumFits = false))
        assertEquals("Major roads (motorways, trunk and primary roads) for long routes; no terrain, paths or places", ROADS_DETAIL_HINT)
    }

    @Test
    fun aCountryAtMainRoadsOnlyIsItsRoadsRow() {
        // The same shape and zooms as T434's row, so the same record: one copy of its tiles, listed under Downloaded by the app.
        val usa = Countries.byCode("USA")!!
        assertEquals(RoadsLayer.roadsArea(usa)!!.id, countryArea(usa, AreaDetail.ROADS)!!.id)
        assertTrue(RoadsLayer.roadsOnly(countryArea(usa, AreaDetail.ROADS)!!))
        assertFalse(RoadsLayer.roadsOnly(countryArea(usa, AreaDetail.LESS)!!))
    }

    @Test
    fun aMainRoadsOnlyAreaIsRoutingDataNotAMap() {
        fun rec(a: AreaOfInterest) = Areas.Record(id = a.id, name = "x", area = a, createdAt = 1L, state = "done", source = "sources", bytes = 9, tiles = 1)
        assertTrue(RoadsRows.routingOnly(rec(disc.at(AreaDetail.ROADS))), "left out of the map's holdings, search and layer A")
        assertFalse(RoadsRows.routingOnly(rec(disc.at(AreaDetail.LESS))))
        assertFalse(RoadsRows.isRoadsRow(rec(disc.at(AreaDetail.ROADS))), "but no country's row: listed under Your areas")
    }

    @Test
    fun itsRowIsUnderYourAreasAndSaysWhatItHolds() {
        val roads = disc.at(AreaDetail.ROADS)
        val r = Areas.Record(id = roads.id, name = "Paradise roads", area = roads, createdAt = 1, state = "done")
        val row = OfflineMapList.rows(OfflineMapList.Inputs(records = listOf(r))).single()
        assertEquals(OfflineMapList.HOLDS_MAIN_ROADS, row.detail.first(), "${row.detail}")
        assertFalse(OfflineMapList.HOLDS_TILES in row.detail, "no place search nor routes inside it")
        assertEquals(null, row.level, "no map level swatch, as a roads row")
        assertEquals(OfflineMapList.Section.YOURS, row.section)
        assertEquals("Main roads only, for long routes: no terrain, paths or places", OfflineMapList.HOLDS_MAIN_ROADS)
    }
}
