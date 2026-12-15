package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.OpenWithRule.Kind
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T505: what a file opened from another app is (by its first bytes, its name, its type), and the lines it says. */
class OpenWithTest {
    private fun gpxText() = File("../shared/src/commonTest/resources/gpx/paradise-out-and-back.gpx").readBytes()

    @Test
    fun byName() {
        assertEquals(Kind.ROUTE, OpenWithRule.kind("paradise-out-and-back.gpx", "application/octet-stream"))
        assertEquals(Kind.ROUTE, OpenWithRule.kind("Walk.GPX", null))
        assertEquals(Kind.PACK, OpenWithRule.kind("rainier-dem.pmtiles", "application/octet-stream"))
        assertEquals(Kind.PACK, OpenWithRule.kind("rainier-dem.PMTiles", "text/xml")) // the name wins over a generic type
        assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind("notes.txt", "application/octet-stream"))
        assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind("track.kml", "application/xml"))
        assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind("gpx", null)) // no extension
    }

    @Test
    fun byType() {
        for (t in OpenWithRule.GPX_TYPES) assertEquals(Kind.ROUTE, OpenWithRule.kind(null, t), t)
        assertEquals(Kind.ROUTE, OpenWithRule.kind("42", "application/gpx+xml; charset=utf-8"))
        assertEquals(Kind.ROUTE, OpenWithRule.kind(null, "Application/GPX+XML"))
        assertEquals(Kind.PACK, OpenWithRule.kind("download", "application/vnd.pmtiles"))
        for (t in OpenWithRule.GENERIC_TYPES) assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind(null, t), t) // a generic type says nothing
        assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind(null, null))
        assertEquals(Kind.UNSUPPORTED, OpenWithRule.kind(null, "image/png"))
    }

    @Test
    fun byContent() {
        val gpx = OpenWithRule.readHead(ByteArrayInputStream(gpxText()))
        assertEquals(OpenWithRule.HEAD_BYTES, gpx.size)
        // The fixture's leading comment runs past 512 bytes; its <gpx element is still in the head.
        assertEquals(OpenWithRule.Decision(Kind.ROUTE, "content"), OpenWithRule.decide("42", "application/octet-stream", gpx))
        val pmtiles = "PMTiles".toByteArray() + byteArrayOf(3, 0, 0, 0)
        assertEquals(OpenWithRule.Decision(Kind.PACK, "content"), OpenWithRule.decide(null, "application/xml", pmtiles))
        assertEquals(OpenWithRule.Decision(Kind.PACK, "content"), OpenWithRule.decide("walk.gpx", null, pmtiles)) // the bytes win
        // A prefixed root, a byte-order mark, a bare root.
        assertEquals(Kind.ROUTE, OpenWithRule.sniff("﻿<?xml version=\"1.0\"?><g:gpx xmlns:g=\"x\">".toByteArray()))
        assertEquals(Kind.ROUTE, OpenWithRule.sniff("<gpx>".toByteArray()))
        // Other XML, text, a graph file: nothing from the bytes, so the name or the type decides.
        assertNull(OpenWithRule.sniff("<?xml version=\"1.0\"?><kml><Document/></kml>".toByteArray()))
        assertNull(OpenWithRule.sniff("my gpx notes".toByteArray()))
        assertNull(OpenWithRule.sniff("<gpxdata/>".toByteArray()))
        assertNull(OpenWithRule.sniff(byteArrayOf(0x44, 0x59, 0x53, 0x47)))
        assertNull(OpenWithRule.sniff(ByteArray(0)))
        assertEquals(OpenWithRule.Decision(Kind.ROUTE, "name"), OpenWithRule.decide("walk.gpx", "application/octet-stream", "not xml".toByteArray()))
        assertEquals(OpenWithRule.Decision(Kind.UNSUPPORTED, "none"), OpenWithRule.decide("notes.txt", "application/octet-stream", "hello".toByteArray()))
        assertEquals(OpenWithRule.Decision(Kind.UNSUPPORTED, "none"), OpenWithRule.decide("doc.xml", "application/xml", "<?xml version=\"1.0\"?><kml/>".toByteArray()))
    }

    @Test
    fun readHeadStopsAtTheEnd() {
        assertEquals(3, OpenWithRule.readHead(ByteArrayInputStream(byteArrayOf(1, 2, 3))).size)
        assertEquals(0, OpenWithRule.readHead(ByteArrayInputStream(ByteArray(0))).size)
    }

    @Test
    fun unsupportedLine() {
        assertEquals("Could not open notes.txt. Dystopo opens GPX files and map packs.", OpenWithRule.unsupportedLine("notes.txt"))
        assertEquals("Dystopo opens GPX files and map packs.", OpenWithRule.unsupportedLine(null))
        assertEquals("Dystopo opens GPX files and map packs.", OpenWithRule.unsupportedLine(" "))
    }

    @Test
    fun progressLine() {
        assertEquals("Importing a.pmtiles: 3 of 9 MB", OpenWithRule.progressLine("a.pmtiles", 3L shl 20, 8_695_364))
        assertEquals("Importing a.pmtiles: 0 of 1 MB", OpenWithRule.progressLine("a.pmtiles", 0, 1))
        assertEquals("Importing a.pmtiles: 5 MB", OpenWithRule.progressLine("a.pmtiles", 5L shl 20, null))
        assertEquals("Importing a.pmtiles: 5 MB, paused until Dystopo is open", OpenWithRule.progressLine("a.pmtiles", 5L shl 20, 0, paused = true))
    }

    /** The manifest's VIEW and SEND filters take exactly [OpenWithRule.TYPES], and VIEW only `content:` URIs. */
    @Test
    fun manifestFiltersAreTheRulesTypes() {
        val xml = File("src/main/AndroidManifest.xml").readText()
        val filters = Regex("<intent-filter>(.*?)</intent-filter>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }.toList()
        fun types(f: String) = Regex("android:mimeType=\"([^\"]+)\"").findAll(f).map { it.groupValues[1] }.toList()
        val view = filters.single { "action.VIEW" in it && "mimeType" in it }
        val send = filters.single { "action.SEND\"" in it }
        assertEquals(OpenWithRule.TYPES.sorted(), types(view).sorted())
        assertEquals(OpenWithRule.TYPES.sorted(), types(send).sorted())
        assertTrue("android:scheme=\"content\"" in view && "android:scheme=" !in send)
        assertTrue(OpenWithRule.TYPES.none { '*' in it })
    }
}
