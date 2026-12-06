package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T444 (the want's specification §4, P1): the routes and the manifest stay and the wire id is the content id. A manifest
 * with `want` in place of `area` is refused by `AreaManifest.parse` (ADR 0033 §3) above [AreaManifest.VERSION] with
 * [NeedsNewerApp] and at it with a plain [IllegalArgumentException] (which the peer's refusal must also catch, pass 3); a
 * v0.1.53 manifest becomes a want of the manifest's id with a user ask; a want with an area form is served as today's
 * manifest, its `area` the same bytes.
 */
class PeerWantTest {
    private val wantObject = linkedMapOf(
        "shape" to linkedMapOf("kind" to "region", "region" to "us-wa"),
        "depths" to linkedMapOf("elevation" to linkedMapOf("max" to 13L), "map" to linkedMapOf("min" to 8L, "max" to 14L)),
    )

    private fun manifest(version: Int) = linkedMapOf<String, Any?>("version" to version.toLong(), "id" to "c1f0e2d3c4b5a6978", "name" to "Washington state", "status" to "ready", "want" to wantObject, "items" to emptyList<Any?>())

    @Test
    fun aManifestWithAWantAndNoAreaIsRefused() {
        val above = assertFailsWith<NeedsNewerApp> { AreaManifest.parse(manifest(AreaManifest.VERSION + 1)) }
        assertTrue(above.message!!.contains("newer than this app reads"), above.message)
        val at = assertFailsWith<IllegalArgumentException> { AreaManifest.parse(manifest(AreaManifest.VERSION)) }
        assertFalse(at is NeedsNewerApp) // a plain one: the peer's refusal catches every IllegalArgumentException of the parse
        assertEquals("manifest without area", at.message)
        assertFailsWith<IllegalArgumentException> { AreaManifest.parse(MiniJson.encode(manifest(1))) }
    }

    @Test
    fun aV0153ManifestBecomesAWantOfItsId() {
        val text = WantFixtures.text("manifest-v0.1.53.json")
        val m = AreaManifest.parse(text)
        assertEquals(3, m.version)
        var n = 0
        val w = WantView.fromManifest(m, { "w" + (++n).toString(16).padStart(16, '0') }, 1_764_700_000_000L)
        assertEquals(m.id, w.contentId)
        assertEquals(m.area.id, w.contentId)
        assertEquals(listOf(Ask.USER), w.asks)
        assertEquals("Mont Blanc massif", w.name)
        assertEquals(WantDepths(13, 8, 14), w.depths)
        assertEquals(m.id, WantView.toRecord(w)!!.id)
        // Its cover is the manifest's tiles: what the peer serves. T466: the want asks those tiles' whole cells, more than the
        // peer's manifest lists (the rest of each cell is the want's own fetch).
        val served0 = Cells.ofItems("peer", m.items.filterIsInstance<TilesItem>())
        val u = WantUnion("peer", demMinZoom = 6)
        assertEquals(served0, u.coverOf(w))
        assertEquals(WantUnion.wholeCells(served0), u.cellsOf(w))
        // Served back (P1): today's manifest under the content id, the `area` object byte for byte.
        val served = AreaManifest(w.contentId!!, w.name, w.area!!, AreaManifest.STATUS_READY, m.items, versions = m.versions)
        @Suppress("UNCHECKED_CAST")
        val areaJson = MiniJson.parseObject(text)["area"] as Map<String, Any?>
        assertEquals(MiniJson.encode(areaJson), MiniJson.encode(served.json()["area"]))
        assertEquals(m.version, served.json()["version"])
    }
}
