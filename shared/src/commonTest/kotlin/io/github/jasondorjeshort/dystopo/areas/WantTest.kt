package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §1): the want's JSON, byte for byte; each refusal of the reading order (version,
 * `shape.kind`, the layer names, each ask's reason, then the fields) keeps the want opaque with its box; unknown flags and
 * keys survive a save; the depth table row by row; the id forms.
 */
class WantTest {
    private val rainier = AreaShape.Polygon(listOf(listOf(AreaPoint(46.78, -121.86), AreaPoint(46.78, -121.66), AreaPoint(46.93, -121.66), AreaPoint(46.93, -121.86))))

    private val want = Want(
        "w3f9c2a7b1e04d5a6", "Rainier", 1_764_700_000_000L, listOf(Ask.USER, Ask.trip("t4c1")), rainier, ZoomTriple(8, 14, 13),
        progress = linkedMapOf("state" to "done", "bytes" to 0L, "versions" to linkedMapOf("10.0.2.2_8765" to linkedMapOf("dem" to "best-v2.aaaa1111"))),
    )

    private fun reparse(w: Want): Want = Want.parse(MiniJson.encode(w.json()))

    @Test
    fun aWantRoundTripsByteForByte() {
        val text = MiniJson.encode(want.json())
        assertEquals(text, MiniJson.encode(Want.parse(text).json()))
        assertEquals(
            listOf("id", "version", "name", "createdAt", "asks", "contentId", "shape", "area", "depths", "flags", "bounds", "maxZoom", "progress"),
            MiniJson.parseObject(text).keys.toList(),
        )
        assertTrue(text.contains("\"depths\":{\"elevation\":{\"max\":13},\"map\":{\"min\":8,\"max\":14}}"), text)
        assertTrue(text.contains("\"asks\":[{\"reason\":\"user\"},{\"reason\":\"trip\",\"tripId\":\"t4c1\"}]"), text)
        val back = Want.parse(text)
        assertNull(back.opaque)
        assertEquals(want.contentId, back.contentId)
        assertEquals(AreaOfInterest(rainier, 8, 14, demMaxZoom = 13).id, back.contentId) // made in memory: the form's id, then stored
        assertEquals(back.contentId, MiniJson.parseObject(text)["contentId"])
        // Every kind of want, each written and read back to the same bytes.
        val kinds = listOf(
            want.edited(AreaOfInterest(rainier, 8, 15)), // a zoom holding
            want.edited(AreaOfInterest(AreaShape.Corridor(listOf(AreaPoint(46.786, -121.735)), 3000.0), 8, 15)), // a shape holding
            Want("w0000000000000001", "glacier-waterton", 0L, listOf(Ask.USER), AreaShape.Box(-114.05, 48.92, -113.8, 49.08), storedDepths = WantDepths(13, 0, 14), pack = "glacier-waterton"),
            Want("w0000000000000002", "Washington state", 0L, listOf(Ask.USER), record = linkedMapOf("id" to "c1f0e2d3c4b5a6978", "bounds" to listOf(-124.8, 45.5, -116.9, 49.0), "zooms" to listOf(8L, 13L))),
            want.copy(asks = listOf(Ask.view(Ask.VIEW_HORIZON), Ask.roads()), flags = WantFlags(keep = false, off = true, released = true, contours = true), storedContentId = "a77d1067270fd6927"),
        )
        for (w in kinds) {
            val t = MiniJson.encode(w.json())
            val r = Want.parse(t)
            assertNull(r.opaque, t)
            assertEquals(t, MiniJson.encode(r.json()))
            assertEquals(w.contentId, r.contentId)
            assertEquals(w.holding, r.holding)
            assertEquals(w.bounds, r.bounds)
        }
        // The navigation ask lives in memory only.
        assertTrue(!MiniJson.encode(want.withAsk(Ask.NAVIGATION).json()).contains("navigation"))
    }

    @Test
    fun eachRefusalInTheReadingOrderKeepsTheWantOpaqueWithItsBox() {
        val base = want.json()
        fun with(vararg kv: Pair<String, Any?>): Map<String, Any?> = LinkedHashMap(base).apply { for ((k, v) in kv) put(k, v) }
        val version = "version" to 2L
        val region = "shape" to linkedMapOf("kind" to "region", "region" to "us-wa")
        val layer = "depths" to linkedMapOf("elevation" to linkedMapOf("max" to 13L), "sky" to linkedMapOf("max" to 10L))
        val ask = "asks" to listOf(linkedMapOf("reason" to "subscription"))
        val field = "area" to linkedMapOf("minZoom" to 8L, "maxZoom" to 99L)
        val cases = listOf(
            with(version, region, layer, ask, field) to "want version 2",
            with(region, layer, ask, field) to "shape kind 'region' is reserved",
            with(layer, ask, field) to "layer 'sky'",
            with(ask, field) to "ask reason 'subscription'",
            with(field) to "maxZoom",
            with("shape" to linkedMapOf("kind" to "hexagon")) to "shape kind 'hexagon'",
            with("asks" to emptyList<Any?>()) to "without asks",
        )
        for ((m, why) in cases) {
            val w = Want.parse(m)
            val o = assertNotNull(w.opaque, why)
            assertTrue(o.reason.contains(why), "${o.reason} should say $why")
            assertEquals(want.bounds, w.bounds) // pinned by its box
            assertEquals(14, w.maxZoom)
            assertEquals(MiniJson.encode(m), MiniJson.encode(w.json())) // written back unchanged
            assertNull(w.contentId) // never listed to a peer
            val box = assertNotNull(w.pinBox())
            assertEquals(PackBounds(-121.86, 46.78, -121.66, 46.93), box.bounds)
        }
        // Without an id or bounds it is not even opaque: the store keeps it in `unreadable`.
        assertFailsWith<IllegalArgumentException> { Want.parse(with(version) - "id") }
        assertFailsWith<IllegalArgumentException> { Want.parse(with(version) - "bounds") }
        val store = WantStore.decode(MiniJson.encode(linkedMapOf("version" to 1, "saveCount" to 3, "wants" to listOf(with(version), with(version) - "id"))))
        assertEquals(1, store.wants.size)
        assertEquals(1, store.unreadable.size)
        assertEquals(3L, store.saveCount)
    }

    @Test
    fun anUnknownFlagAndKeySurviveASave() {
        @Suppress("UNCHECKED_CAST")
        val m = LinkedHashMap(want.json()).apply {
            put("flags", LinkedHashMap(get("flags") as Map<String, Any?>).apply { put("hidden", true) })
            put("asks", listOf(linkedMapOf("reason" to "user", "since" to 5L)))
            put("subscription", linkedMapOf("every" to "week"))
        }
        val w = Want.parse(m)
        assertNull(w.opaque)
        assertEquals(mapOf("hidden" to true), w.flags.unknown)
        assertEquals(mapOf("since" to 5L), w.asks.single().extra)
        val saved = WantStore(listOf(w), saveCount = 1).encode()
        val back = WantStore.decode(saved).wants.single()
        assertEquals(w.flags, back.flags)
        assertEquals(w.asks, back.asks)
        assertEquals(mapOf("subscription" to mapOf("every" to "week")), back.extra)
        assertTrue(saved.contains("\"hidden\":true") && saved.contains("\"subscription\":{\"every\":\"week\"}") && saved.contains("\"since\":5"), saved)
    }

    @Test
    fun theDepthTableRowByRow() {
        fun d(lo: Int, hi: Int, dem: Int? = null) = WantDepths.of(ZoomTriple(lo, hi, dem))
        assertEquals(WantDepths(15, 8, 14), d(8, 15)) // full: map to the lesser of maxZoom and 14
        assertEquals(WantDepths(13, 8, 14), d(8, 14, 13)) // medium
        assertEquals(WantDepths(13, 8, 13), d(8, 13)) // less
        assertEquals(WantDepths(16, 8, 14), d(8, 16))
        assertEquals(WantDepths(0, 5, 7), d(5, 7, 0)) // a demMaxZoom 0 area at zoom 7: elevation 0, the source clamps it
        assertEquals(WantDepths(null, 9, 12), d(9, 12, 0)) // the peak form: no elevation
        assertEquals(WantDepths(null, 7, 7), d(7, 7)) // T444h: the roads form (a roads row, a "Main roads only" area): no elevation
        assertEquals(WantDepths(null, 7, 7), WantDepths.of(ZoomTriple.of(AreaOfInterest(AreaShape.Box(-121.9, 46.7, -121.6, 47.0), 8, 15).at(AreaDetail.ROADS))))
        assertEquals(WantDepths(7, 6, 7), d(6, 7)) // z6 to z7 is no roads form
        assertEquals(WantDepths(16, null, null), d(15, 16)) // minZoom past 14: no map
        // The triple wins over stored depths; a want with no triple reads its stored depths.
        @Suppress("UNCHECKED_CAST")
        val lying = LinkedHashMap(want.json()).apply { put("depths", linkedMapOf("elevation" to linkedMapOf("max" to 3L))) }
        assertEquals(WantDepths(13, 8, 14), Want.parse(lying).depths)
        val pack = Want("w0000000000000001", "glacier-waterton", 0L, listOf(Ask.USER), AreaShape.Box(-114.05, 48.92, -113.8, 49.08), storedDepths = WantDepths(12, 0, 14), pack = "glacier-waterton")
        assertEquals(WantDepths(12, 0, 14), reparse(pack).depths)
        assertEquals(14, reparse(pack).maxZoom)
    }

    @Test
    fun theIdForms() {
        val id = WantIds.next(Random(1)) { false }
        assertTrue(Regex("w[0-9a-f]{16}").matches(id), id)
        assertTrue(want.contentId!!.startsWith("a"))
        // A want with neither a triple nor a pack: the `c` id of its shape and depths.
        val c = Want("w0000000000000003", "Rainier", 0L, listOf(Ask.USER), rainier, storedDepths = WantDepths(13, 8, 14))
        assertTrue(Regex("c[0-9a-f]{16}").matches(c.contentId!!), c.contentId)
        assertEquals(c.contentId, reparse(c).contentId)
        assertTrue(c.contentId != c.copy(storedDepths = WantDepths(15, 8, 14)).contentId)
        // A pack found by its file is keyed by its pack and has no content id.
        assertNull(Want("w0000000000000004", "p", 0L, listOf(Ask.USER), AreaShape.Box(1.0, 1.0, 2.0, 2.0), storedDepths = WantDepths(12, 0, 14), pack = "p").contentId)
    }
}
