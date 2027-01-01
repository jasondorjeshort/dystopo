package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList as L
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.ManifestItem
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T434 (ADR 0073, the roads rows; ADR 0075, "Every holding listed"): a roads row is an area record told by its id, listed under
 * "Downloaded by the app" with its country; a country an area touches without one is offered as Get; its manifest is z7 vector
 * tiles alone, with no margin and nothing made from elevation. Public places only (Rainier, Glacier).
 */
class RoadsRowsTest {
    private val us = Countries.byCode("USA")!!
    private val usRoads = RoadsLayer.roadsArea(us)!!
    private val paradise = AreaOfInterest(
        AreaShape.Polygon(listOf(listOf(AreaPoint(46.781, -121.752), AreaPoint(46.781, -121.718), AreaPoint(46.797, -121.718), AreaPoint(46.797, -121.752)))), 8, 14, "Paradise",
    )
    private val glacier = AreaOfInterest(
        AreaShape.Polygon(listOf(listOf(AreaPoint(48.7, -114.2), AreaPoint(48.7, -113.6), AreaPoint(49.2, -113.6), AreaPoint(49.2, -114.2)))), 8, 13, "Glacier",
    )

    private fun rec(a: AreaOfInterest, name: String = a.name ?: a.id, state: String = "done", bytes: Long = 30_000_000) =
        Areas.Record(id = a.id, name = name, area = a, createdAt = 10, state = state, source = "x", bytes = bytes, estimateBytes = bytes, tiles = if (bytes > 0) 331 else 0)

    @Test
    fun aRoadsRowIsToldByItsIdAndNoOtherAreaIs() {
        val row = rec(usRoads, us.name)
        assertEquals("USA", RoadsRows.countryOf(row)?.code)
        assertTrue(RoadsRows.isRoadsRow(row))
        assertFalse(RoadsRows.isRoadsRow(rec(paradise)))
        // An area at z7 alone of another shape (a "Main roads only" area) is no roads row, though it feeds B the same way.
        val roadsOnly = paradise.withZooms(7, 7)
        assertTrue(RoadsLayer.roadsOnly(roadsOnly))
        assertFalse(RoadsRows.isRoadsRow(rec(roadsOnly, us.name)))
    }

    @Test
    fun anAreaHeldOffersTheRowsOfTheCountriesItTouchesUntilTheyAreOnThePhone() {
        val offers = RoadsRows.offers(listOf(rec(paradise), rec(glacier)))
        assertEquals(listOf("USA", "CAN"), offers.map { it.country })
        val usOffer = offers.first()
        assertEquals(us.name, usOffer.name)
        assertTrue(usOffer.bytes in 26_000_000L..45_000_000L, "${usOffer.bytes}")
        // Once the US row is on the phone (in any state) only Canada is offered; an area still downloading offers nothing.
        assertEquals(listOf("CAN"), RoadsRows.offers(listOf(rec(paradise), rec(glacier), rec(usRoads, us.name, state = "pending"))).map { it.country })
        assertEquals(emptyList(), RoadsRows.offers(listOf(rec(paradise, state = "downloading", bytes = 0))))
        assertEquals(emptyList(), RoadsRows.holders(listOf(rec(paradise, state = "downloading")), first = { true }), "its first download brings them")
        // The rows themselves and the areas at z7 alone offer nothing.
        assertEquals(emptyList(), RoadsRows.offers(listOf(rec(usRoads, us.name))))
    }

    @Test
    fun theRowsAreListedByTheAppWithTheirCountryAndTheOffersAsGet() {
        val records = listOf(rec(paradise), rec(usRoads, us.name))
        val offer = RoadsLayer.Offer("CAN", "Canada", 798, 79_800_000)
        val rows = L.rows(L.Inputs(records = records, roads = mapOf(usRoads.id to us.name), roadsOffers = listOf(offer), worldBytes = 2_000_000))
        val road = rows.single { it.recordId == usRoads.id }
        assertEquals("Roads for long routes, United States of America", road.name)
        assertEquals(L.Section.APP, road.section)
        assertEquals(L.SAVED, road.state)
        assertEquals(L.ROADS_LINE, road.detail.first())
        assertTrue(L.REMOVE in road.actions && L.SHOW_ON_MAP in road.actions, "${road.actions}")
        assertFalse(L.RENAME in road.actions || "Detail" in road.actions, "${road.actions}")
        assertNull(road.level)
        val get = rows.single { it.id == "app:roads:CAN" }
        assertEquals("Roads for long routes, Canada", get.name)
        assertEquals(L.NOT_ON_PHONE, get.state)
        assertEquals(listOf("Get (about 76 MB)"), get.actions)
        assertEquals(0L, get.bytes, "an offer holds nothing")
        assertEquals("About 76 MB to get", get.sizeLine)
        assertNull(road.sizeLine)
        assertEquals(L.Section.APP, get.section)
        // Yours first, then the app's records, then the offers before the world overview.
        assertEquals(listOf(paradise.id, usRoads.id, null, null), rows.map { it.recordId })
        assertEquals(L.WORLD_ID, rows.last().id)
        // The budget's sum counts the row's bytes and not the offer.
        assertEquals(30_000_000L + 30_000_000L + 2_000_000L, L.budgetRowsBytes(rows))
    }

    @Test
    fun aRowThatWaitsOffersToContinueAndARemovalKeepsItsTitle() {
        val waiting = rec(usRoads, us.name, state = "partial").copy(error = WAITS_FOR_TAP, autoResume = AutoResume(stopped = AutoResume.STOP_CAP))
        val row = L.rows(L.Inputs(records = listOf(waiting), roads = mapOf(usRoads.id to us.name), coverage = mapOf(usRoads.id to 0.5))).single()
        assertEquals("50% saved", row.state)
        assertTrue(L.CONTINUE in row.actions, "${row.actions}")
        val gone = L.rows(L.Inputs(removals = listOf(Areas.Removal(rec(usRoads, us.name), 5)), roads = mapOf(usRoads.id to us.name))).single()
        assertEquals("Roads for long routes, United States of America", gone.name)
        assertEquals(L.Section.APP, gone.section)
        assertTrue(gone.state.startsWith(L.REMOVING))
    }

    /** T573b: an area an older app saved in parts is on the phone as far as it goes, so the roads of its country are offered beside it. */
    @Test
    fun anAreaHeldInPartIsOfferedItsRoads() {
        val part = rec(paradise, "Paradise", state = "partial")
        assertEquals(emptyList(), RoadsRows.holders(listOf(part.copy(bytes = 0, tiles = 0))))
        assertEquals(listOf(part.id), RoadsRows.holders(listOf(part.copy(bytes = 0, heldInPart = true))).map { it.id })
        assertEquals(listOf(part.id), RoadsRows.holders(listOf(part)).map { it.id }, "and so is one of today's that stopped halfway")
        // T637: whatever its download does
        for (s in listOf("cancelled", "downloading", "pending")) {
            assertEquals(listOf(part.id), RoadsRows.holders(listOf(part.copy(state = s))).map { it.id }, s)
            assertEquals(emptyList(), RoadsRows.holders(listOf(part.copy(state = s, bytes = 0, tiles = 0))), s)
        }
    }

    /** T583a: "Edit shape" made a "Main roads only" area larger: long routes go over the roads it holds while the rest waits, and while it is fetched. */
    @Test
    fun anAreaMadeLargerKeepsItsLongRoutesWhileTheRestIsFetched() {
        val roads = rec(paradise.withZooms(7, 7), "Paradise")
        assertTrue(RoadsRows.feeds(roads))
        assertTrue(RoadsRows.feeds(roads.copy(state = "partial")))
        assertTrue(RoadsRows.feeds(roads.copy(state = "downloading")), "its pass runs")
        assertTrue(RoadsRows.feeds(roads.copy(state = "cancelled", cancelled = true)), "T637: the user stopped it")
        assertTrue(RoadsRows.feeds(roads.copy(state = "pending")), "T637: it waits")
        assertFalse(RoadsRows.feeds(roads.copy(state = "cancelled", cancelled = true, bytes = 0, tiles = 0)))
        assertFalse(RoadsRows.feeds(roads.copy(state = "downloading", bytes = 0, tiles = 0)), "a new area holds nothing yet")
        assertFalse(RoadsRows.feeds(roads.copy(state = "pending", bytes = 0, tiles = 0)))
        assertFalse(RoadsRows.feeds(rec(paradise, state = "downloading")), "no main roads of its own")
        for (s in listOf("partial", "downloading", "cancelled", "pending")) assertFalse(RoadsRows.feeds(rec(usRoads, us.name, state = s)), "a country's roads count once they are whole: $s")
        assertTrue(RoadsRows.feeds(rec(usRoads, us.name)))
    }

    /** T573c: a row goes with the last area of its country only while nothing of it is on the phone and nobody asked for the row itself. */
    @Test
    fun anUnfinishedRowThatCameWithAnAreaGoesWithTheLast() {
        val waiting = rec(usRoads, us.name, state = "pending", bytes = 0)
        fun gone(row: Areas.Record, vararg beside: Areas.Record, came: Boolean = true) = RoadsRows.leftBehind(listOf(row) + beside) { it == row.id && came }
        assertEquals(listOf(waiting.id), gone(waiting))
        assertEquals(emptyList(), gone(waiting, rec(paradise)), "another area touches the country")
        assertEquals(listOf(waiting.id), gone(waiting, rec(paradise).copy(pack = "rainier")), "a map file asks for no roads")
        val part = waiting.copy(state = "partial", bytes = 4_000)
        assertEquals(listOf(part.id), gone(part), "a part of it is saved")
        assertEquals(emptyList(), gone(part, rec(paradise)))
        for (r in listOf(waiting, part)) assertEquals(emptyList(), gone(r, came = false), "asked for by Get, or no record how it came")
        assertEquals(emptyList(), gone(rec(usRoads, us.name)), "whole")
    }

    /** T573c: a Remove cut by a kill after the area left the list: the next start takes its row, by the same rule, and never by a list that may lack an area. */
    @Test
    fun aStartTakesTheRowThatACutRemoveLeft() {
        val part = rec(usRoads, us.name, state = "partial", bytes = 4_000)
        fun left(vararg list: Areas.Record, ready: Boolean = true, partly: Boolean = false, unreadable: Int = 0, came: Boolean = true) =
            RoadsRows.leftOver(ListState(list.toList(), ready, partly, unreadable)) { it == part.id && came }
        assertEquals(listOf(part.id), left(part))
        assertEquals(emptyList(), left(part, rec(paradise)))
        assertEquals(emptyList(), left(part, came = false))
        assertEquals(listOf(emptyList(), emptyList(), emptyList<String>()), listOf(left(part, ready = false), left(part, partly = true), left(part, unreadable = 1)))
    }

    @Test
    fun aRoadsRowsManifestIsItsZoomSevenVectorTilesAloneWithNoMargin() {
        val m = AreaDownload.localManifest(usRoads, "https://example.invalid")
        val tiles = m.items.filterIsInstance<TilesItem>()
        assertEquals(listOf(AreaManifest.ROUTE_OSM), tiles.map { it.route })
        assertEquals(setOf(7), tiles.single().tiles.keys)
        assertEquals(RoadsLayer.estimate(usRoads).first, tiles.single().count)
        assertFalse(m.items.any { it.kind == ManifestItem.KIND_CONTOURS }, "nothing is made from elevation")
        assertTrue(AreaDownload.zooms(usRoads, null).first.isEmpty())
        // Other areas keep their elevation and their margin.
        assertTrue(AreaDownload.localManifest(paradise, "https://example.invalid").items.filterIsInstance<TilesItem>().any { it.route == AreaManifest.ROUTE_DEM })
    }

    @Test
    fun aRecordPutBeforeItsFirstStartIsANewDownload() {
        val pending = Areas.Record(id = usRoads.id, name = us.name, area = usRoads, createdAt = 1, state = "pending", source = "x")
        assertTrue(AreaDownload.neverStarted(pending))
        assertFalse(AreaDownload.neverStarted(pending.copy(state = "done")))
        assertFalse(AreaDownload.neverStarted(pending.copy(bytes = 10)))
    }
}
