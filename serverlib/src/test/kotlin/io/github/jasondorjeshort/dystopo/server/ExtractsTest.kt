package io.github.jasondorjeshort.dystopo.server

import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.OsmPackMetadata
import io.github.jasondorjeshort.dystopo.packs.OsmPackWriter
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T64: OSM extracts on disk (PBF header, sidecars, coverage) and outdoors builds from them, offline. */
class ExtractsTest {
    private val dir: File = Files.createTempDirectory("extracts-test").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    // ---- a synthetic .osm.pbf header (the first blob only, which is all Extracts reads) ----

    private fun varint(o: ByteArrayOutputStream, v: Long) {
        var x = v
        while (x and 0x7fL.inv() != 0L) {
            o.write(((x and 0x7f) or 0x80).toInt())
            x = x ushr 7
        }
        o.write(x.toInt())
    }

    private fun tag(o: ByteArrayOutputStream, field: Int, wire: Int) = varint(o, (field shl 3 or wire).toLong())
    private fun bytesField(o: ByteArrayOutputStream, field: Int, b: ByteArray) {
        tag(o, field, 2); varint(o, b.size.toLong()); o.write(b)
    }
    private fun zigzag(v: Long) = (v shl 1) xor (v shr 63)

    /** A PBF whose header says [bbox] (w, s, e, n) and the replication time [ts] (seconds), zlib-compressed. */
    private fun pbf(file: File, bbox: BoundingBox?, ts: Long?) {
        val block = ByteArrayOutputStream()
        if (bbox != null) {
            val b = ByteArrayOutputStream()
            listOf(bbox.west, bbox.east, bbox.north, bbox.south).forEachIndexed { i, d -> tag(b, i + 1, 0); varint(b, zigzag(Math.round(d * 1e9))) }
            bytesField(block, 1, b.toByteArray())
        }
        bytesField(block, 4, "OsmSchema-V0.6".toByteArray())
        bytesField(block, 16, "test".toByteArray())
        if (ts != null) { tag(block, 32, 0); varint(block, ts) }
        val raw = block.toByteArray()
        val z = Deflater().run { setInput(raw); finish(); val buf = ByteArray(raw.size + 64); val n = deflate(buf); end(); buf.copyOf(n) }
        val blob = ByteArrayOutputStream().also { tag(it, 2, 0); varint(it, raw.size.toLong()); bytesField(it, 3, z) }.toByteArray()
        val header = ByteArrayOutputStream().also { bytesField(it, 1, "OSMHeader".toByteArray()); tag(it, 3, 0); varint(it, blob.size.toLong()) }.toByteArray()
        file.parentFile.mkdirs()
        DataOutputStream(file.outputStream()).use { it.writeInt(header.size); it.write(header); it.write(blob); it.write(ByteArray(100)) }
    }

    /** Roughly Washington state. */
    private val wa = BoundingBox(-124.85, 45.54, -116.91, 49.01)
    private val tsOct8 = 1791490866L // 2026-10-08T20:21:06Z

    /** Mount Rainier National Park and surroundings: far over the Overpass cap. */
    private val rainierPark = "-122.05,46.6,-121.4,47.1"

    @Test
    fun readsBboxAndDateFromThePbfHeader() {
        val f = File(dir, "extracts/washington-261008.osm.pbf")
        pbf(f, wa, tsOct8)
        val h = Extracts.readHeader(f)
        val b = assertNotNull(h.bbox)
        assertEquals(wa.west, b.west, 1e-7); assertEquals(wa.south, b.south, 1e-7); assertEquals(wa.east, b.east, 1e-7); assertEquals(wa.north, b.north, 1e-7)
        assertEquals(tsOct8, h.replicationTimestamp)
        assertEquals("test", h.writingProgram)

        val e = Extracts(dir = File(dir, "extracts")).all().single()
        assertEquals("washington", e.name)
        assertEquals("2026-10-08T20:21:06Z", e.date)
        assertEquals("pbf-header", e.dateSource)
        assertEquals("pbf-header", e.bboxSource)
        assertEquals("washington 2026-10-08", e.label)
    }

    @Test
    fun sidecarAndConfigOverrideAndProblemsAreListed() {
        val ex = File(dir, "extracts")
        pbf(File(ex, "region-latest.osm.pbf"), null, null) // no bbox anywhere: a problem, never used
        pbf(File(ex, "small.osm.pbf"), wa, tsOct8)
        File(ex, "small.json").writeText("""{"name": "rainier-area", "bbox": [-122.5, 46.4, -121.0, 47.3], "date": "2026-09-01"}""")
        val other = File(dir, "elsewhere/big.osm.pbf").also { pbf(it, BoundingBox(-125.0, 42.0, -116.0, 49.5), tsOct8) }
        val extracts = Extracts(listOf(Extracts.Configured(other, name = "pnw")), ex)
        val all = extracts.all()
        assertEquals(listOf("pnw", "rainier-area"), all.map { it.name })
        assertTrue(extracts.problems.keys.single().endsWith("region-latest.osm.pbf"), extracts.problems.toString())
        val small = all.last()
        assertEquals("sidecar", small.bboxSource)
        assertEquals("2026-09-01", small.date)
        // The smallest extract that holds the box wins; a box beyond it goes to the bigger one; none past both.
        assertEquals("rainier-area", extracts.covering(Extracts.parseBbox(rainierPark))?.name)
        assertEquals("pnw", extracts.covering(BoundingBox(-123.5, 46.0, -122.0, 47.0))?.name)
        assertNull(extracts.covering(BoundingBox(6.8, 45.8, 7.0, 45.9)))
        // A new file dropped in is found without a restart.
        pbf(File(ex, "tiny.osm.pbf"), BoundingBox(-121.9, 46.7, -121.6, 46.95), null)
        assertEquals("tiny", extracts.covering(BoundingBox(-121.8, 46.75, -121.7, 46.85))?.name)
        assertEquals("file-mtime", extracts.all().first { it.name == "tiny" }.dateSource)
        assertEquals("washington", Extracts.regionName(File("washington-2026-10-08.osm.pbf")))
    }

    @Test
    fun notAPbfIsAProblem() {
        val ex = File(dir, "extracts").apply { mkdirs() }
        File(ex, "junk.osm.pbf").writeText("hello, not protobuf")
        val extracts = Extracts(dir = ex)
        assertTrue(extracts.all().isEmpty())
        assertTrue("no bbox" in extracts.problems.values.single(), extracts.problems.toString())
    }

    // ---- builds ----

    private val png: ByteArray = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB).let { img ->
        for (j in 0 until 256) for (i in 0 until 256) img.setRGB(i, j, Terrarium.encode(1500f + i))
        ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private val ofmFetches = AtomicInteger()

    private fun live() = LiveTiles(
        emptyList(), emptyList(), cacheRoot = File(dir, "cache"), outDir = File(dir, "out"), threads = 2,
        generateDem = { LiveTiles.LiveDem(png, listOf("3dep", "geoid18", "egm2008")) },
        fetchOfm = { ofmFetches.incrementAndGet(); null },
        ofmTileJson = { """{"tiles":["https://example.invalid/planet/b7/{z}/{x}/{y}.pbf"],"vector_layers":[]}""" },
    )

    /** Fake tilebuild: records its input and writes a small outdoors archive. */
    private class FakeTilebuild : OutdoorsTileBuilder {
        val inputs = mutableListOf<File>()
        val sourceIds = mutableListOf<List<String>>()
        override fun unavailable(): String? = null
        override fun describe() = "fake"
        override fun build(
            osmXml: File, out: File, box: BoundingBox, zooms: IntRange, sourceIds: List<String>,
            cancelled: () -> Boolean, log: (String) -> Unit,
        ): Map<String, Any?> {
            inputs += osmXml
            this.sourceIds += sourceIds
            val writer = OsmPackWriter(Gzip.compress)
            for (z in zooms.first..minOf(zooms.last, 10)) for (t in WebMercator.tilesCovering(box, z)) writer.add(t.z, t.x, t.y, "mvt".toByteArray())
            val ids = listOf("osm", "osm-water-polygons", "openmaptiles") + sourceIds
            val registry = SourceRegistry.builtIn
            val meta = OsmPackMetadata(
                name = out.nameWithoutExtension, bounds = listOf(box.west, box.south, box.east, box.north),
                minZoom = zooms.first, maxZoom = zooms.last, vectorLayers = emptyList(),
                attribution = registry.attribution(ids), attributionHtml = registry.attributionHtml(ids),
                provenance = ids, license = "ODbL-1.0", profile = "outdoors", schema = "Dystopo outdoors 1",
            )
            out.parentFile.mkdirs()
            out.outputStream().use { os -> writer.finish(ByteSink { os.write(it) }, meta) }
            return mapOf("totalSeconds" to 1.0, "profile" to "Dystopo outdoors 1")
        }
    }

    private class NoOverpass {
        val calls = AtomicInteger()
        fun post(url: String, body: String, timeout: Duration, into: File): Int { calls.incrementAndGet(); return 500 }
    }

    private fun await(b: BuildRoutes, id: String): BuildRoutes.Job {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val j = b.job(id)!!
            if (!j.active) return j
            Thread.sleep(20)
        }
        error("build $id did not finish: ${b.job(id)!!.json()}")
    }

    @Test
    fun outdoorsBuildUsesACoveringExtractWithoutOverpass() {
        val ex = File(dir, "cache/extracts")
        val pbfFile = File(ex, "washington-261008.osm.pbf").also { pbf(it, wa, tsOct8) }
        val overpass = NoOverpass()
        val tb = FakeTilebuild()
        val builds = BuildRoutes(
            live(), File(dir, "out"), OverpassSource(File(dir, "cache/overpass"), "https://overpass.invalid/x", 0.05, 60, overpass::post), tb,
            extracts = Extracts(dir = ex),
        )

        val sources = builds.sources(mapOf("bbox" to rainierPark))
        @Suppress("UNCHECKED_CAST") val outdoors = sources["outdoors"] as Map<String, Any?>
        assertEquals("extract", outdoors["source"])
        assertEquals("outdoors", outdoors["profile"])
        @Suppress("UNCHECKED_CAST") assertEquals(true, (sources["extracts"] as List<Map<String, Any?>>).single()["covers"])
        @Suppress("UNCHECKED_CAST") assertEquals(false, (sources["overpass"] as Map<String, Any?>)["underCap"])

        val job = builds.submit(mapOf("name" to "rainier-park", "bbox" to rainierPark, "minZoom" to "8", "maxZoom" to "10", "profile" to "outdoors"))
        val done = await(builds, job.id)
        assertEquals(BuildRoutes.Status.DONE, done.status, done.json().toString())
        assertEquals("extract", done.osmSource)
        assertEquals("outdoors", done.osmProfile)
        assertEquals(pbfFile.absolutePath, tb.inputs.single().absolutePath)
        assertEquals(listOf(emptyList()), tb.sourceIds, "an extract credits osm (the profile's own), not overpass")
        assertEquals(0, overpass.calls.get())
        assertEquals(0, ofmFetches.get())
        @Suppress("UNCHECKED_CAST") val prov = done.json()["provenance"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val osmExtract = prov["osmExtract"] as Map<String, Any?>
        assertEquals("washington", osmExtract["name"])
        assertEquals("2026-10-08T20:21:06Z", osmExtract["date"])
        assertTrue("osm" in done.osmProvenance, done.osmProvenance.toString())
        assertTrue(File(dir, "out/rainier-park-outdoors.pmtiles").isFile)

        // source=overpass skips the extract: the park box is over the cap, so 413 (no request sent).
        val e = assertFailsWith<BuildRoutes.Refused> {
            builds.submit(mapOf("name" to "p2", "bbox" to rainierPark, "minZoom" to "8", "maxZoom" to "10", "profile" to "outdoors", "source" to "overpass"))
        }
        assertEquals(413, e.status)
        assertEquals(0, overpass.calls.get())
        assertEquals(400, assertFailsWith<BuildRoutes.Refused> { builds.submit(mapOf("name" to "p3", "bbox" to rainierPark, "profile" to "outdoors", "source" to "planet")) }.status)
    }

    @Test
    fun boxOutsideEveryExtractFallsBackOrIsRefused() {
        val ex = File(dir, "cache/extracts")
        pbf(File(ex, "washington-261008.osm.pbf"), wa, tsOct8)
        val builds = BuildRoutes(
            live(), File(dir, "out"), OverpassSource(File(dir, "cache/overpass"), "https://overpass.invalid/x", 0.05, 60, NoOverpass()::post), FakeTilebuild(),
            extracts = Extracts(dir = ex),
        )
        val alps = "6.6,45.6,7.2,46.0" // Mont Blanc massif: over the cap and outside Washington
        val e = assertFailsWith<BuildRoutes.Refused> { builds.submit(mapOf("name" to "mb", "bbox" to alps, "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors")) }
        assertEquals(422, e.status, "no extract covers the box: unprocessable, not too large (T66)")
        assertTrue("no configured OSM extract covers" in e.message!! && "washington" in e.message!!, e.message)
        val forced = assertFailsWith<BuildRoutes.Refused> {
            builds.submit(mapOf("name" to "mb", "bbox" to "6.85,45.8,6.9,45.85", "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors", "source" to "extract"))
        }
        assertEquals(422, forced.status)

        @Suppress("UNCHECKED_CAST") val out = builds.sources(mapOf("bbox" to alps))["outdoors"] as Map<String, Any?>
        assertEquals("openfreemap", out["source"])
        assertEquals(true, out["needsFallback"])

        val job = builds.submit(mapOf("name" to "mb", "bbox" to alps, "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors", "fallback" to "1"))
        assertEquals("openfreemap", job.osmSource)
        assertEquals("openmaptiles", job.osmProfile)
        assertTrue(job.warnings.single().contains("OpenFreeMap"), job.warnings.toString())
        await(builds, job.id)
    }

    // ---- T66: region polygons and downloads on demand ----

    /** An L-shaped "state": the box -124..-117, 45.5..49 without its north-east quarter, plus a hole. */
    private val lPoly = """
        test-state
        1
           -124.0 45.5
           -117.0 45.5
           -117.0 47.0
           -120.0 47.0
           -120.0 49.0
           -124.0 49.0
           -124.0 45.5
        END
        !2
           -123.0 46.0
           -122.8 46.0
           -122.8 46.2
           -123.0 46.2
        END
        END
    """.trimIndent()

    @Test
    fun polyCoverageIsThePolygonNotItsBbox() {
        val p = OsmPoly.parse(lPoly)
        assertEquals("test-state", p.name)
        assertEquals(BoundingBox(-124.0, 45.5, -117.0, 49.0), p.bbox)
        assertTrue(p.covers(BoundingBox(-122.05, 46.6, -121.4, 47.1)), "inside the L")
        assertTrue(!p.covers(BoundingBox(-119.0, 47.5, -118.0, 48.0)), "the missing quarter is inside the bbox but not the polygon")
        assertTrue(!p.covers(BoundingBox(-120.5, 46.5, -119.5, 47.5)), "a box across the inner corner")
        assertTrue(!p.covers(BoundingBox(-123.1, 45.9, -122.7, 46.3)), "a box around the hole")
        assertTrue(!p.covers(BoundingBox(-122.95, 46.05, -122.85, 46.15)), "a box inside the hole")
        assertFailsWith<IllegalArgumentException> { OsmPoly.parse("x\n1\n 1 2\n") }

        // The same polygon beside an extract replaces its bbox coverage.
        val ex = File(dir, "extracts")
        pbf(File(ex, "test-state-latest.osm.pbf"), BoundingBox(-124.0, 45.5, -117.0, 49.0), tsOct8)
        val corner = BoundingBox(-119.0, 47.5, -118.0, 48.0)
        assertTrue(Extracts(dir = ex).all().single().covers(corner), "bbox only")
        File(ex, "test-state.poly").writeText(lPoly)
        val e = Extracts(dir = ex).all().single()
        assertEquals("poly", e.json()["coverage"])
        assertTrue(!e.covers(corner))
        assertTrue(e.covers(BoundingBox(-122.05, 46.6, -121.4, 47.1)))
    }

    /** A fake Geofabrik: the .poly and a PBF per region, counting requests. */
    private inner class FakeGeofabrik(val pbfBytes: () -> ByteArray) {
        val requests = mutableListOf<String>()
        fun open(url: String): Triple<Int, Long, java.io.InputStream> {
            synchronized(requests) { requests += url }
            return when {
                url.endsWith("/test-state.poly") -> lPoly.toByteArray().let { Triple(200, it.size.toLong(), it.inputStream()) }
                url.endsWith("/test-state-latest.osm.pbf") || url.endsWith("/test-state-260101.osm.pbf") -> pbfBytes().let { Triple(200, it.size.toLong(), it.inputStream()) }
                else -> Triple(404, 0L, ByteArray(0).inputStream())
            }
        }
    }

    private fun pbfBytes(bbox: BoundingBox): ByteArray = File(dir, "tmp-${System.nanoTime()}.osm.pbf").let { f -> pbf(f, bbox, tsOct8); f.readBytes().also { f.delete() } }

    @Test
    fun downloadsTheRegionWhosePolygonCoversTheBox() {
        val ex = File(dir, "cache/extracts")
        val fake = FakeGeofabrik { pbfBytes(BoundingBox(-124.0, 45.5, -117.0, 49.0)) }
        val downloads = ExtractDownloads(listOf("https://geofabrik.invalid/north-america/us/test-state", "https://geofabrik.invalid/europe/nowhere-latest.osm.pbf"), ex, open = fake::open)
        assertEquals(listOf("test-state", "nowhere"), downloads.regions.map { it.name })
        val tb = FakeTilebuild()
        val overpass = NoOverpass()
        val builds = BuildRoutes(
            live(), File(dir, "out"), OverpassSource(File(dir, "cache/overpass"), "https://overpass.invalid/x", 0.05, 60, overpass::post), tb,
            extracts = Extracts(dir = ex), downloads = downloads,
        )
        @Suppress("UNCHECKED_CAST") val sources = builds.sources(mapOf("bbox" to rainierPark))
        @Suppress("UNCHECKED_CAST") val outdoors = sources["outdoors"] as Map<String, Any?>
        assertEquals("extract", outdoors["source"])
        @Suppress("UNCHECKED_CAST") assertEquals("test-state", (outdoors["download"] as Map<String, Any?>)["name"])
        assertTrue(fake.requests.none { it.endsWith(".osm.pbf") }, "asking costs only the .poly files: ${fake.requests}")

        // The missing quarter: inside the region's bbox, outside its polygon, over the Overpass cap: 422.
        val e = assertFailsWith<BuildRoutes.Refused> {
            builds.submit(mapOf("name" to "corner", "bbox" to "-119.4,47.4,-118.6,48.1", "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors"))
        }
        assertEquals(422, e.status)

        val job = builds.submit(mapOf("name" to "park", "bbox" to rainierPark, "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors"))
        val done = await(builds, job.id)
        assertEquals(BuildRoutes.Status.DONE, done.status, done.json().toString())
        assertEquals("extract", done.osmSource)
        assertEquals("test-state-latest.osm.pbf", tb.inputs.single().name)
        @Suppress("UNCHECKED_CAST") val dl = done.json()["download"] as Map<String, Any?>
        assertEquals("test-state", dl["name"])
        assertTrue((dl["bytes"] as Long) > 0)
        assertTrue(File(ex, "test-state.poly").isFile && File(ex, "test-state-latest.osm.pbf").isFile)
        assertEquals("poly", Extracts(dir = ex).all().single().json()["coverage"])
        assertEquals(1, fake.requests.count { it.endsWith(".osm.pbf") })
        assertEquals(0, overpass.calls.get())

        // From now on the extract is on disk: no second download.
        val again = await(builds, builds.submit(mapOf("name" to "park2", "bbox" to rainierPark, "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors")).id)
        assertEquals(BuildRoutes.Status.DONE, again.status)
        assertNull(again.json()["download"], "built from the extract on disk")
        assertEquals(1, fake.requests.count { it.endsWith(".osm.pbf") })
    }

    @Test
    fun aDownloadOverTheCapOrNotAPbfFailsTheJobAndLeavesNothing() {
        val ex = File(dir, "cache/extracts")
        val tooBig = ExtractDownloads(listOf("https://geofabrik.invalid/x/test-state"), ex, maxBytes = 10, open = FakeGeofabrik { ByteArray(100) }::open)
        val r = tooBig.regions.single()
        val e = assertFailsWith<java.io.IOException> { tooBig.download(r) }
        assertTrue("limit" in e.message!!, e.message)
        val junk = ExtractDownloads(listOf("https://geofabrik.invalid/x/test-state"), ex, open = FakeGeofabrik { "<html>busy</html>".toByteArray() }::open)
        assertFailsWith<java.io.IOException> { junk.download(junk.regions.single()) }
        assertTrue(ex.listFiles().orEmpty().none { it.name.contains("osm.pbf") }, ex.listFiles()?.map { it.name }.toString())
        assertFailsWith<IllegalArgumentException> { ExtractDownloads(listOf("washington"), ex) }
    }

    @Test
    fun aPinnedSnapshotIsDownloadedOnlyWithItsChecksum() {
        // T92: CI pins a dated Geofabrik snapshot and its SHA-256, so every run reads the same bytes.
        val ex = File(dir, "cache/extracts")
        val bytes = pbfBytes(BoundingBox(-124.0, 45.5, -117.0, 49.0))
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val url = "https://geofabrik.invalid/x/test-state-260101.osm.pbf"
        val wrong = ExtractDownloads(listOf(url), ex, open = FakeGeofabrik { bytes }::open, sha256 = mapOf("test-state" to "0".repeat(64)))
        val r = wrong.regions.single()
        assertEquals("test-state", r.name)
        assertEquals("260101", r.pin)
        assertEquals(url, r.pbfUrl)
        assertEquals("https://geofabrik.invalid/x/test-state.poly", r.polyUrl)
        val e = assertFailsWith<java.io.IOException> { wrong.download(r) }
        assertTrue("sha256" in e.message!! && sha in e.message!!, e.message)
        assertTrue(ex.listFiles().orEmpty().none { it.name.contains("osm.pbf") }, "nothing published on a mismatch")

        val fake = FakeGeofabrik { bytes }
        val pinned = ExtractDownloads(listOf(url), ex, open = fake::open, sha256 = mapOf("test-state" to sha.uppercase()))
        val f = pinned.download(pinned.regions.single())
        assertEquals("test-state-260101.osm.pbf", f.name)
        assertEquals(sha, pinned.lastSha256["test-state"])
        assertEquals(listOf(url), fake.requests.filter { it.endsWith(".osm.pbf") })
        val listed = Extracts(dir = ex).all().single()
        assertEquals("test-state", listed.name)
        assertEquals("poly", listed.json()["coverage"])
        assertEquals("260101", pinned.describe().single()["pin"])
        assertFailsWith<IllegalArgumentException> { ExtractDownloads(listOf(url), ex, sha256 = mapOf("test-state" to "abc")) }
    }

    @Test
    fun aFailureWithoutATextIsNamedInPlainWords() {
        assertEquals("could not connect to the host", failureText(java.net.ConnectException()))
        assertEquals("timed out", failureText(java.net.SocketTimeoutException()))
        assertEquals("the connection was closed", failureText(java.nio.channels.ClosedChannelException()))
        assertEquals("no route to host", failureText(java.net.NoRouteToHostException()))
        assertEquals("input or output error", failureText(java.io.IOException(" ")))
        assertEquals("the data ended early", failureText(java.io.EOFException()))
        assertEquals("HTTP 503", failureText(java.io.IOException("HTTP 503")))

        // The job says it: the outline is read, then the connection for the extract is refused.
        val fake = FakeGeofabrik { ByteArray(0) }
        val builds = buildsWith(
            ExtractDownloads(
                listOf("https://geofabrik.invalid/north-america/us/test-state"), File(dir, "cache/extracts"),
                open = { url -> if (url.endsWith(".osm.pbf")) throw java.net.ConnectException() else fake.open(url) },
            ),
        )
        val job = await(builds, builds.submit(park()).id)
        assertEquals(BuildRoutes.Status.FAILED, job.status)
        assertEquals("downloading the test-state extract failed: could not connect to the host", job.json()["error"])
    }

    // ---- T597: an outline that could not be read is asked again ----

    /** [FakeGeofabrik] behind a network that refuses connections until [up] is set, and a clock the test moves. */
    private inner class FlakyHost {
        val fake = FakeGeofabrik { pbfBytes(BoundingBox(-124.0, 45.5, -117.0, 49.0)) }
        val nowMs = AtomicLong(1_000)
        val polyAsks = AtomicInteger()
        @Volatile var up = false
        val downloads = ExtractDownloads(listOf("https://geofabrik.invalid/north-america/us/test-state"), File(dir, "cache/extracts"), open = ::open, clock = nowMs::get)

        fun open(url: String): Triple<Int, Long, java.io.InputStream> {
            if (url.endsWith(".poly")) polyAsks.incrementAndGet()
            if (!up) throw java.net.ConnectException()
            return fake.open(url)
        }
    }

    private fun buildsWith(downloads: ExtractDownloads) = BuildRoutes(
        live(), File(dir, "out"), OverpassSource(File(dir, "cache/overpass"), "https://overpass.invalid/x", 0.05, 60, NoOverpass()::post), FakeTilebuild(),
        extracts = Extracts(dir = File(dir, "cache/extracts")), downloads = downloads,
    )

    private fun park(vararg more: Pair<String, String>) =
        mapOf("name" to "park", "bbox" to rainierPark, "minZoom" to "8", "maxZoom" to "9", "profile" to "outdoors") + more

    @Test
    fun anOutlineThatCouldNotBeReadIsAskedAgainWithoutARestart() {
        val host = FlakyHost()
        val builds = buildsWith(host.downloads)
        val e = assertFailsWith<BuildRoutes.Refused> { builds.submit(park()) }
        assertEquals(1, host.polyAsks.get())
        host.up = true
        host.nowMs.addAndGet(60_000)
        val done = await(builds, builds.submit(park()).id)
        assertEquals(BuildRoutes.Status.DONE, done.status, done.json().toString())
        assertEquals("extract", done.osmSource)
        assertEquals(2, host.polyAsks.get())

        assertEquals(503, e.status)
        assertTrue("could not be read" in e.message!! && "test-state" in e.message!! && "ConnectException" in e.message!!, e.message)
        assertTrue("covers it" !in e.message!! && "null" !in e.message!!, e.message)
    }

    @Test
    fun requestsDuringTheWaitSendNoSecondFetchAndTheWaitGrows() {
        val host = FlakyHost()
        val builds = buildsWith(host.downloads)
        fun refused() = assertFailsWith<BuildRoutes.Refused> { builds.submit(park()) }
        assertEquals(10, refused().retryAfterS)
        repeat(50) { refused(); builds.sources(mapOf("bbox" to rainierPark)); builds.limits() }
        host.nowMs.addAndGet(9_999)
        assertEquals(1, refused().retryAfterS)
        assertEquals(1, host.polyAsks.get(), "asked once in the first 10 s")
        // Each failure doubles the wait, up to 10 minutes.
        host.nowMs.addAndGet(1)
        for (wait in listOf(20, 40, 80, 160, 320, 600, 600)) {
            val before = host.polyAsks.get()
            assertEquals(wait, refused().retryAfterS)
            host.nowMs.addAndGet(wait * 1000L - 1)
            refused()
            assertEquals(before + 1, host.polyAsks.get(), "one fetch in the $wait s")
            host.nowMs.addAndGet(1)
        }
    }

    @Test
    fun manyRequestsAtOnceShareOneFetchAndAnotherRegionIsNotHeldUp() {
        val gate = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val asks = AtomicInteger()
        val slow = ExtractDownloads(
            listOf("https://geofabrik.invalid/x/slow", "https://geofabrik.invalid/x/test-state"), File(dir, "cache/extracts"),
            open = { url ->
                if (url.endsWith("/slow.poly")) { asks.incrementAndGet(); asked.countDown(); gate.await(30, TimeUnit.SECONDS) }
                lPoly.toByteArray().let { Triple(200, it.size.toLong(), it.inputStream()) }
            },
        )
        val (first, second) = slow.regions
        val pool = Executors.newFixedThreadPool(8)
        try {
            val waiting = (1..8).map { pool.submit<OsmPoly?> { slow.poly(first) } }
            assertTrue(asked.await(10, TimeUnit.SECONDS))
            assertNotNull(slow.poly(second), "answered while the other region's outline is still on its way")
            assertTrue(waiting.none { it.isDone })
            gate.countDown()
            waiting.forEach { assertNotNull(it.get(10, TimeUnit.SECONDS)) }
            assertEquals(1, asks.get())
        } finally {
            gate.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun aFallbackIsNotBuiltWhileAnOutlineMayStillBeRead() {
        val host = FlakyHost()
        val builds = buildsWith(host.downloads)
        // The phone always sends fallback=1: a moment without network must not give it the lesser map.
        val e = assertFailsWith<BuildRoutes.Refused> { builds.submit(park("fallback" to "1")) }
        assertEquals(503, e.status)
        @Suppress("UNCHECKED_CAST") val outdoors = builds.sources(mapOf("bbox" to rainierPark))["outdoors"] as Map<String, Any?>
        assertEquals(10, outdoors["retryAfterS"])
        assertTrue("could not be read" in outdoors["why"].toString(), outdoors.toString())
        @Suppress("UNCHECKED_CAST") val region = ((builds.limits()["extractDownloads"] as Map<String, Any?>)["regions"] as List<Map<String, Any?>>).single()
        assertEquals("ConnectException", region["problem"])
        assertEquals(10, region["retryInS"])
        host.nowMs.addAndGet(10_000)
        assertEquals(503, assertFailsWith<BuildRoutes.Refused> { builds.submit(park("fallback" to "1")) }.status)
        // The third failure in a row: no longer a moment, so the fallback asked for is built, and says why.
        host.nowMs.addAndGet(20_000)
        val job = builds.submit(park("fallback" to "1"))
        assertEquals("openfreemap", job.osmSource)
        assertTrue("outline of the extract test-state could not be read" in job.warnings.single(), job.warnings.toString())
        await(builds, job.id)
        // Without the fallback it is still "try again".
        assertEquals(503, assertFailsWith<BuildRoutes.Refused> { builds.submit(park("name" to "park3")) }.status)
        // A box an extract on disk holds needs no outline.
        pbf(File(dir, "cache/extracts/washington-261008.osm.pbf"), wa, tsOct8)
        val local = builds.submit(park("name" to "park2"))
        assertEquals("extract", local.osmSource)
        await(builds, local.id)
    }

    @Test
    fun aRegionTheHostDoesNotHaveIsSetAside() {
        val downloads = ExtractDownloads(listOf("https://geofabrik.invalid/europe/nowhere"), File(dir, "cache/extracts"), open = FakeGeofabrik { ByteArray(0) }::open)
        val builds = buildsWith(downloads)
        val e = assertFailsWith<BuildRoutes.Refused> { builds.submit(park()) }
        assertEquals(422, e.status)
        assertTrue("outline of the extract nowhere could not be read" in e.message!! && "HTTP 404" in e.message!!, e.message)
        val job = builds.submit(park("fallback" to "1"))
        assertEquals("openfreemap", job.osmSource)
        await(builds, job.id)
    }

    @Test
    fun aRefusalSaysOverHttpWhenToAskAgain() {
        val builds = buildsWith(FlakyHost().downloads)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { builds.handle(it, it.requestURI.path) }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/build?name=park&bbox=$rainierPark&minZoom=8&maxZoom=9&profile=outdoors"
            val r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(503, r.statusCode())
            assertEquals("10", r.headers().firstValue("Retry-After").orElse(null))
            assertTrue("could not be read (ConnectException)" in r.body() && "Try again in 10 s" in r.body(), r.body())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aDamagedOutlineOnDiskIsFetchedAgainAndReplaced() {
        val file = File(dir, "cache/extracts/test-state.poly").apply { parentFile.mkdirs() }
        // Empty, cut within a section, and cut between sections, where what is left would read as a whole polygon.
        for (bad in listOf("", lPoly.take(60), lPoly.substringBefore("!2"))) {
            file.writeText(bad)
            val host = FlakyHost()
            assertEquals(503, assertFailsWith<BuildRoutes.Refused> { buildsWith(host.downloads).submit(park()) }.status)
            assertEquals(bad, file.readText(), "kept until there is a good one")
            host.up = true
            host.nowMs.addAndGet(10_000)
            assertNotNull(host.downloads.poly(host.downloads.regions.single()))
            assertEquals(lPoly, file.readText())
            assertEquals(2, host.polyAsks.get())
        }
        // A whole one is used with no request.
        val host = FlakyHost()
        assertNotNull(host.downloads.poly(host.downloads.regions.single()))
        assertEquals(0, host.polyAsks.get())
    }

    @Test
    fun theHostGetsTwoOutlineRequestsAtOnceAtMost() {
        val gate = CountDownLatch(1)
        val two = CountDownLatch(2)
        val now = AtomicInteger()
        val most = AtomicInteger()
        val all = ExtractDownloads(
            (1..6).map { "https://geofabrik.invalid/x/region$it" }, File(dir, "cache/extracts"),
            open = {
                most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                two.countDown()
                gate.await(30, TimeUnit.SECONDS)
                now.decrementAndGet()
                lPoly.toByteArray().let { b -> Triple(200, b.size.toLong(), b.inputStream()) }
            },
        )
        val pool = Executors.newFixedThreadPool(6)
        try {
            val asks = all.regions.map { r -> pool.submit<OsmPoly?> { all.poly(r) } }
            assertTrue(two.await(10, TimeUnit.SECONDS), "two at once")
            Thread.sleep(200) // time for a third to come, if one could
            gate.countDown()
            asks.forEach { assertNotNull(it.get(10, TimeUnit.SECONDS)) }
            assertEquals(2, most.get())
        } finally {
            gate.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun askingWhatABuildWouldUseWaitsForOutlinesOnce() {
        val gate = CountDownLatch(1)
        val silent = ExtractDownloads(
            listOf("https://geofabrik.invalid/x/test-state"), File(dir, "cache/extracts"),
            open = { gate.await(30, TimeUnit.SECONDS); throw java.net.ConnectException() }, askWaitMs = 3_000,
        )
        try {
            val started = System.nanoTime()
            @Suppress("UNCHECKED_CAST") val outdoors = buildsWith(silent).sources(mapOf("bbox" to rainierPark))["outdoors"] as Map<String, Any?>
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("still being read" in outdoors["why"].toString(), outdoors.toString())
            assertTrue(ms in 2_900..5_500, "$ms ms")
        } finally {
            gate.countDown()
        }
    }
}
