package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.packs.HeldHere
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T574 (ADR 0089 item 12): the one editor's circle, its live line of what is downloaded, and what stands in Download's place. */
class AroundEditorTest {
    private val rainier = AreaPoint(46.853, -121.76)
    private val km = ContourUnits.METERS
    private val mi = ContourUnits.FEET
    private val mb = 1_048_576L

    private fun itemsOf(a: AreaOfInterest): List<TilesItem> =
        AreaManifest.tileItems(a, a.demZooms(6, 15), a.osmZooms(14))

    /** A circle of 5 km, a strip about 750 m wide across Mount Rainier, a 1 degree box. */
    private val shapes = listOf(
        "circle" to AreaOfInterest.around(rainier, 5_000.0, 8, 15),
        "strip" to AreaDraw.area(listOf(AreaPoint(46.78, -121.86), AreaPoint(46.78, -121.85), AreaPoint(46.93, -121.66), AreaPoint(46.93, -121.67))),
        "box" to regionArea(PackBounds(-122.26, 46.35, -121.26, 47.35), 15, null),
    )

    // --- the live line ---

    @Test
    fun theCardCountsTheTilesTheDownloadFetches() {
        // T571 on an emulator (finding 2026-12-23-the-offline-areas-before-blocks): a 5 km circle at Full stored 1,414 tiles, 119,375,709 bytes; the card said 554.
        val items = itemsOf(shapes[0].second)
        assertEquals(1_414L, walkCellsOf(items, "s", direct = false).first.tileCount, "what the walk takes")
        val f = areaFetch(items, "s", direct = false, held = null)
        assertEquals(1_414L, f.tiles, "what the card says")
        assertTrue(f.bytes in 119_375_709L..119_375_709L * 115 / 100, "${f.bytes}: up to 15% over the bytes measured there, never under")
        assertEquals("Downloads about 128 MB (1,414 tiles)", fetchLine(f))
    }

    @Test
    fun onThreeShapesTheLineIsWhatTheWalkIsMissing() {
        for ((name, area) in shapes) for (direct in listOf(false, true)) for (d in AreaDetail.entries) {
            val at = area.at(d)
            val items = if (d == AreaDetail.ROADS) AreaManifest.tileItems(at, null, 7..7, 0) else itemsOf(at)
            val wanted = walkCellsOf(items, "s", direct).first
            // Held: the tiles of a smaller circle at less detail, fetched before.
            val before = AreaOfInterest.around(rainier, 2_000.0, 8, 13)
            val held = HeldTiles.of(walkCellsOf(itemsOf(before), "s", false).first)
            val union = WantUnion("s", demMinZoom = 6)
            for (h in listOf(HeldTiles.NONE, held)) {
                // The walk's own list (what a download takes, cell by cell), its tiles not held.
                val walk = CellProgress(wanted, h, CellLedgerView.EMPTY).toFetch().map { it.toFetch() }.toList()
                val f = areaFetch(items, "s", direct, h)
                assertEquals(walk.sumOf { it.tiles.toLong() }, f.tiles, "$name ${d.key} direct=$direct")
                assertEquals(walk.sumOf { it.tiles * AreaManifest.estimate(it.key.route, it.key.z) }, f.bytes, "$name ${d.key} direct=$direct")
                assertEquals(wanted.tileCount, f.areaTiles)
                assertEquals(f.areaTiles - f.tiles, f.heldTiles)
            }
            // The count from the rows, a country's first figure, is the same as from the cells.
            val quick = areaFetch(items, "s", direct, null)
            assertEquals(wanted.tileCount, quick.tiles, "$name ${d.key} direct=$direct")
            assertEquals(union.bytes(wanted), quick.bytes)
            assertFalse(quick.heldKnown)
        }
    }

    @Test
    fun aTwentyKilometreCircleIsCountedAtEveryDetailWellWithinASecond() {
        val area = AreaOfInterest.around(rainier, 20_000.0, 8, 15)
        val held = HeldTiles.of(walkCellsOf(itemsOf(AreaOfInterest.around(rainier, 5_000.0, 8, 15)), "s", false).first)
        fun run() = AreaDetail.MAPS.sumOf { areaFetch(itemsOf(area.at(it)), "s", false, held).tiles }
        run() // warmed up
        val t0 = System.nanoTime()
        val tiles = run()
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("T574: a 20 km circle's three map details, $tiles tiles to fetch, counted in $ms ms")
        assertTrue(ms < 1_000, "$ms ms")
    }

    @Test
    fun theLinesWords() {
        assertEquals("Downloads about 1.2 GB (12,000 tiles)", fetchLine(AreaFetch(12_000, 1_288_490_189, 12_000, 0, true)))
        assertTrue(fetchLine(AreaFetch(1, 10_000, 3, 2, true)).endsWith("(1 tile)"))
        assertEquals("All 40 tiles are on this phone already; Download keeps them", fetchLine(AreaFetch(0, 0, 40, 40, true)))
        assertEquals(listOf("Full", "Medium", "Less", "Main roads only"), PICKER_DETAILS.map { pickerDetailLabel(it, null) })
        assertEquals("Full (about 230 MB)", pickerDetailLabel(DETAIL_FULL, 230 * mb))
        assertEquals("On this phone at full detail", heldLine(held(1.0)))
        assertEquals("Download around Camp Muir", AreaPicker.titleOf(AreaPicker.Mode.Around(rainier, 5_000.0, place = "Camp Muir")))
        assertEquals("Download around here", AreaPicker.titleOf(AreaPicker.Mode.Around(rainier, 5_000.0)))
        assertEquals("Download this area", AreaPicker.titleOf(AreaPicker.Mode.Draw))
    }

    // --- what stands in Download's place ---

    private fun held(share: Double): HeldHere.Held = PackBounds(-121.80, 46.80, -121.70, 46.90).let { box ->
        HeldHere.held(box, HeldHere.Ask(DETAIL_FULL, false), listOf(HeldHere.Holding("rainier-fine", HeldHere.Kind.MAP, if (share >= 1.0) box else PackBounds(-121.80, 46.80, -121.75, 46.90), 14, 14, routing = true)))
    }

    private fun plan(bytes: Long, budgetMb: Long = 2048): AreaDownload.Plan = shapes[0].second.let { a ->
        AreaDownload.Plan(a, AreaManifest(a.id, "x", a, AreaManifest.STATUS_READY, listOf(TilesItem("dem", "png", "", emptyMap(), bytes))), "phone", 0, 0, budgetMb)
    }

    private fun summary(p: AreaDownload.Plan, f: AreaFetch?, revision: Long = 0, held: HeldHere.Held? = null, kept: Set<String> = emptySet()) =
        AreaPicker.Summary(revision, p, null, false, null, held = held?.let { mapOf(DETAIL_FULL to it) }, fetch = f?.let { mapOf(DETAIL_FULL to it) }.orEmpty(), kept = kept)

    @Test
    fun theBudgetRefusesWhatTheLineSays() {
        // The shape's own tiles would fit the budget of 100 MB; the cells the download takes would not.
        val s = summary(plan(60 * mb, budgetMb = 100), AreaFetch(1_414, 128 * mb, 1_414, 0, true))
        assertTrue(AreaPicker.refusalOf(s)!!.startsWith("This area is about 128 MB;"), AreaPicker.refusalOf(s))
        assertNull(AreaPicker.refusalOf(summary(plan(60 * mb, budgetMb = 100), AreaFetch(400, 30 * mb, 1_414, 1_014, true))), "most of it is on the phone")
    }

    @Test
    fun downloadWaitsForTheShapeInView() {
        val f = AreaFetch(1_414, 128 * mb, 1_414, 0, true)
        assertTrue(AreaPicker.ready(summary(plan(60 * mb), f)))
        assertFalse(AreaPicker.ready(summary(plan(60 * mb), null)), "no count yet: the refusal is not known")
        assertFalse(AreaPicker.ready(summary(plan(60 * mb), f, revision = -1)), "the count of the shape a moment ago")
        assertFalse(AreaPicker.ready(null))
    }

    @Test
    fun aShapeAnotherMapOrAreaHoldsIsStillDownloaded() {
        // ADR 0089: an area keeps what it names, so only this very area, saved and done, has nothing left to download.
        val inAMap = summary(plan(60 * mb), AreaFetch(0, 0, 1_414, 1_414, true), held = held(1.0))
        assertNull(AreaPicker.nothingNewOf(inAMap))
        assertNull(AreaPicker.refusalOf(inAMap))
        assertEquals("On this phone at full detail", AreaPicker.heldLineOf(inAMap))
        val itself = summary(plan(60 * mb), AreaFetch(0, 0, 1_414, 1_414, true), kept = setOf(DETAIL_FULL))
        assertEquals("Already on this phone: nothing new at this detail", AreaPicker.refusalOf(itself))
        // Something held in the shape's box but none of the shape's own tiles: no line about it.
        assertNull(AreaPicker.heldLineOf(summary(plan(60 * mb), AreaFetch(1_414, 128 * mb, 1_414, 0, true), held = held(0.5))))
        assertEquals("Part of this area is on this phone at full detail", AreaPicker.heldLineOf(summary(plan(60 * mb), AreaFetch(700, 60 * mb, 1_414, 714, true), held = held(0.5))))
    }

    @Test
    fun onlyThisVeryAreaSavedAndDoneIsAlreadyKept() {
        val whole = AreaFetch(0, 0, 40, 40, true)
        assertTrue(alreadyKept(whole, "done"))
        assertFalse(alreadyKept(whole, null), "every tile only viewed, or another area's: Download keeps them")
        for (state in listOf("partial", "cancelled", "pending", "failed")) assertFalse(alreadyKept(whole, state), state)
        assertFalse(alreadyKept(AreaFetch(3, 1, 40, 37, true), "done"), "some of it is gone or old: Download brings it")
        assertFalse(alreadyKept(AreaFetch(0, 0, 40, 40, false), "done"), "not looked up")
        assertFalse(alreadyKept(null, "done"))
    }

    @Test
    fun aMapsOwnTilesAreCountedApart() {
        val items = itemsOf(shapes[0].second.at(AreaDetail.LESS))
        val wanted = walkCellsOf(items, "s", false).first
        val first = wanted.walk().first { it.tiles > 1 }
        val packs = HashMap<io.github.jasondorjeshort.dystopo.areas.CellKey, Long>()
        val held = heldWithPacks(cached = { if (it == first.key) 0L else it.wholeMask }, inPack = { k, _, _ -> k == first.key }, anyPack = true, packs = packs)
        val f = areaFetch(items, "s", false, held, packs)
        assertEquals(0L, f.tiles)
        assertEquals(first.tiles.toLong(), f.mapTiles)
        assertEquals(f.areaBytes, areaFetch(items, "s", false, null).bytes)
        // They go with the map, so the line does not promise them.
        assertTrue(fetchLine(f).endsWith("tiles are on this phone already"), fetchLine(f))
    }

    @Test
    fun theStartingPolygonIsAsMuchOfTheViewAsLeavesItsCornersInReach() {
        val d = 2.625f
        val (l, t, r, b) = viewBand(411 * d, 891 * d, 150 * d, d)
        assertEquals(listOf(40f, 166f, 371f, 447.3f), listOf(l, t, r, b).map { Math.round(it / d * 10) / 10f })
        // Nothing measured at the top yet, and a tall card open there.
        assertTrue(viewBand(411 * d, 891 * d, 0f, d)[1] > 70 * d)
        assertTrue(viewBand(411 * d, 891 * d, 500 * d, d)[1] < 260 * d)
        // On its side the corners stay apart.
        val side = viewBand(891 * d, 411 * d, 150 * d, d)
        assertTrue(side[3] - side[1] >= 95 * d && side[1] >= 0f, side.toList().toString())
    }

    @Test
    fun aServicesValueNeverMovesTheRadiusTheOtherWay() {
        val most = snapRadius(35_000.0, mi)
        val last = (radiusSteps(mi).size - 1).toFloat()
        assertEquals(most, radiusAsked(most, last, mi), "clamped to where it stands")
        assertEquals("12 mi", radiusText(radiusAsked(most, last - 1, mi), mi))
        assertEquals(20_000.0, radiusAsked(20_000.0, 20f, km))
        assertEquals(20_000.0, radiusAsked(19_000.0, 20f, km))
        assertEquals(6_000.0, radiusAsked(5_200.0, 6.2f, km), "a step from between two")
        assertEquals(5_000.0, radiusAsked(5_200.0, 4.2f, km))
        assertEquals(15_000.0, radiusAsked(5_000.0, 15f, km), "set outright")
        assertEquals(500.0, radiusAsked(500.0, 0f, km))
    }

    @Test
    fun theLineIsNeverTheFormerShapes() {
        val f = AreaFetch(1_414, 128 * mb, 1_414, 0, true)
        assertEquals("Downloads about 128 MB (1,414 tiles)", AreaPicker.fetchLineOf(summary(plan(60 * mb), f)))
        assertNull(AreaPicker.fetchLineOf(summary(plan(60 * mb), f, revision = -1)), "no drag under way, another shape's count: Measuring")
        // "Download keeps them" only beside a Download that does it.
        val held = AreaFetch(0, 0, 40, 40, true)
        assertEquals("All 40 tiles are on this phone already; Download keeps them", AreaPicker.fetchLineOf(summary(plan(60 * mb), held)))
        assertEquals("All 40 tiles are on this phone already", AreaPicker.fetchLineOf(summary(plan(60 * mb, budgetMb = 10), held)), "refused by the budget")
    }

    // --- the circle ---

    @Test
    fun theHandleIsOnTheCircleAndSaysItsRadius() {
        for (r in listOf(500.0, 5_000.0, 20_000.0)) for (b in listOf(0.0, 90.0, 200.0, 359.0)) {
            val p = CircleEdge.point(rainier, r, b)
            assertEquals(r, CircleEdge.distanceM(rainier, p), 0.01)
            assertEquals(b, CircleEdge.bearingDeg(rainier, p), 0.01)
        }
        // On the ring as drawn (72 corners just outside the disc).
        val drawn = PolygonRings.circle(rainier, 5_000.0, 72)
        assertTrue(drawn.all { abs(CircleEdge.distanceM(rainier, it) - 5_000.0) < 10 })
        // Beside the 180th meridian the handle crosses it.
        val fiji = AreaPoint(-16.8, 179.99)
        assertTrue(CircleEdge.point(fiji, 5_000.0, 90.0).lon < -179.9)
        assertEquals(5_000.0, CircleEdge.distanceM(fiji, CircleEdge.point(fiji, 5_000.0, 90.0)), 0.01)
    }

    @Test
    fun aDraggedRadiusIsTheOneTheTextSays() {
        assertEquals(5_200.0, snapRadius(5_237.4, km), 1e-6)
        assertEquals("5.2 km", radiusText(snapRadius(5_237.4, km), km))
        assertEquals("5 km", radiusText(5_000.0, km))
        assertEquals(5_000.0, defaultRadius(km))
        assertEquals("3 mi", radiusText(defaultRadius(mi), mi))
        assertEquals("0.1 km", radiusText(snapRadius(3.0, km), km), "never nothing")
        assertEquals(20_000.0, snapRadius(35_000.0, km), 1e-6)
        assertEquals("12.4 mi", radiusText(snapRadius(35_000.0, mi), mi))
        assertTrue(snapRadius(35_000.0, mi) <= AreaPicker.MAX_RADIUS_M)
    }

    @Test
    fun aCircleOpensAtTheDetailForItsSize() {
        assertEquals(DETAIL_FULL, circleDetail(defaultRadius(km)))
        assertEquals(DETAIL_FULL, circleDetail(defaultRadius(mi)))
        assertEquals(DETAIL_FULL, circleDetail(500.0))
        assertEquals(DETAIL_MEDIUM, circleDetail(snapRadius(5_100.0, km)))
        assertEquals(DETAIL_MEDIUM, circleDetail(AreaPicker.MAX_RADIUS_M))
    }

    @Test
    fun aTappedDetailStaysWhateverTheRuleSays() {
        val s = summary(plan(60 * mb), AreaFetch(1_414, 128 * mb, 1_414, 0, true))
        val before = AreaPicker.detailChoice
        try {
            for (d in PICKER_DETAILS) { AreaPicker.detailChoice = d; assertEquals(d, AreaPicker.detailOf(s)) }
        } finally {
            AreaPicker.detailChoice = before
        }
    }

    @Test
    fun theRadiusIsSteppedWithoutADrag() {
        assertEquals(21, radiusSteps(km).size)
        assertTrue(radiusSteps(mi).last() <= AreaPicker.MAX_RADIUS_M)
        assertEquals(6_000.0, nextRadius(5_000.0, true, km))
        assertEquals(4_000.0, nextRadius(5_000.0, false, km))
        assertEquals(6_000.0, nextRadius(5_200.0, true, km), "from between two steps, the next one")
        assertEquals(5_000.0, nextRadius(5_200.0, false, km))
        assertEquals(20_000.0, nextRadius(20_000.0, true, km))
        assertEquals(100.0, nextRadius(100.0, false, km), "a step down never grows it")
        // Dragged past the last whole mile (20 km is 12.4 mi): a step up never makes it smaller.
        val most = snapRadius(35_000.0, mi)
        assertEquals("12.4 mi", radiusText(nextRadius(most, true, mi), mi))
        assertEquals("12 mi", radiusText(nextRadius(most, false, mi), mi))
        // From the smallest to the largest, one step at a time, each a different radius.
        var r = 500.0
        var n = 0
        while (r < 20_000.0) { val next = nextRadius(r, true, km); assertTrue(next > r); r = next; n++ }
        assertEquals(20, n)
        assertEquals(5f, radiusPosition(5_000.0, km))
        assertEquals(5.2f, radiusPosition(5_200.0, km), 1e-4f)
        assertEquals(0f, radiusPosition(100.0, km))
        assertEquals(20f, radiusPosition(20_000.0, km))
    }

    @Test
    fun theCameraFollowsOnlyACircleThatLeftItsFit() {
        fun b(r: Double) = AreaOfInterest.around(rainier, r).bounds
        assertTrue(fitNeeded(null, b(5_000.0)))
        val fit = circleFit(b(5_000.0))
        assertTrue(fit.maxLon > b(5_000.0).maxLon, "room beside the handle")
        for (r in listOf(3_000.0, 5_000.0, 5_500.0)) assertFalse(fitNeeded(fit, b(r)), "$r")
        for (r in listOf(2_000.0, 6_000.0, 12_000.0)) assertTrue(fitNeeded(fit, b(r)), "$r")
    }

    // --- the view as a polygon, and what earlier versions wrote ---

    @Test
    fun aViewPannedAroundTheWorldIsBroughtBack() {
        val ring = listOf(AreaPoint(47.0, -122.0), AreaPoint(46.0, -122.0), AreaPoint(46.0, -121.0), AreaPoint(47.0, -121.0))
        assertEquals(ring, viewRing(ring))
        assertEquals(ring, viewRing(ring.map { it.copy(lon = it.lon + 360) }))
        assertNull(viewRing(ring.map { it.copy(lon = it.lon + 301.5) }), "across the 180th meridian")
        // Longitudes read back wrapped on the far side: never the polygon round the rest of the world.
        fun wrapped(vararg lons: Double) = ring.zip(lons.toList()) { p, x -> p.copy(lon = x) }
        assertNull(viewRing(wrapped(179.5, 179.5, -179.5, -179.5)))
        assertNull(viewRing(listOf(AreaPoint(0.0, 179.0), AreaPoint(-1.0, 179.7), AreaPoint(0.0, -179.5), AreaPoint(1.0, 179.9))), "one corner of a turned view")
        assertTrue(viewRing(ring.map { it.copy(lat = it.lat + 38.5) })!!.all { it.lat <= AreaOfInterest.MAX_LAT })
    }

    @Test
    fun aRecordOfAnEarlierVersionIsTheEditorsOwnShape() {
        // The files of v0.1.13 (the repo's fixtures): the circle and the drawn area the editor makes there now have those records' ids.
        fun file(name: String) = javaClass.getResource("/areas/$name")!!.readText()
        val circle = AreaOfInterest.around(AreaPoint(46.786, -121.735), 5_000.0, AreaPicker.MIN_ZOOM, AreaPicker.FULL_MAX_ZOOM)
        assertEquals("a3331977ee67a76d9", circle.id)
        assertTrue("\"id\":\"a3331977ee67a76d9\",\"name\":\"Around Paradise\"" in file("areas-v0.1.13.json"))
        val drawn = AreaDraw.area(listOf(AreaPoint(46.77, -121.76), AreaPoint(46.77, -121.71), AreaPoint(46.8, -121.71), AreaPoint(46.8, -121.76)))
        assertEquals("a7c4424148cc46560", drawn.id)
        assertTrue("\"id\":\"a7c4424148cc46560\",\"name\":\"Drawn area" in file("areas2-v0.1.13.json"))
        // The text v0.1.60's Record.json writes (its writer and the shape's are unchanged since; the ids worked out outside the app).
        val stored = listOf(
            """{"id":"ae93f0f6bf96a6e3d","name":"Around the summit","kind":"corridor","content":"tiles","pinned":true,"state":"done","source":"http://10.0.2.2:8765","pack":null,"tripId":null,"bytes":119375709,"estimateBytes":68660000,"tiles":554,"error":null,"downloadMs":51869,"createdAt":1765000000000,"bounds":[-121.826,46.808,-121.694,46.898],"lengthM":null,"zooms":[8,15],"area":{"kind":"corridor","line":[[-121.76,46.853]],"bufferM":5000.0,"minZoom":8,"maxZoom":15,"name":"Around the summit"},"versions":{}}""" to
                AreaOfInterest.around(rainier, 5_000.0, AreaPicker.MIN_ZOOM, AreaPicker.FULL_MAX_ZOOM),
            """{"id":"a2a385b09207972b2","name":"Drawn area","kind":"polygon","content":"tiles","pinned":true,"state":"done","source":"http://10.0.2.2:8765","pack":null,"tripId":null,"bytes":1,"estimateBytes":1,"tiles":1,"error":null,"downloadMs":null,"createdAt":1765000000000,"bounds":[-121.77,46.74,-121.7,46.84],"lengthM":null,"zooms":[8,14],"area":{"kind":"polygon","rings":[[[-121.77,46.74],[-121.7,46.74],[-121.7,46.84],[-121.77,46.84],[-121.77,46.74]]],"bufferM":0.0,"minZoom":8,"maxZoom":14,"demMaxZoom":13,"name":"Drawn area"},"versions":{},"version":3}""" to
                regionArea(PackBounds(-121.77, 46.74, -121.70, 46.84), AreaDetail.MEDIUM, null),
        )
        for ((text, made) in stored) {
            val r = Areas.Record.parse(MiniJson.parseObject(text))
            assertNull(r.opaque)
            assertEquals(r.id, r.area.id)
            assertEquals(r.id, made.id, "the editor's shape there is this record")
            assertEquals(MiniJson.parseObject(text)["area"], MiniJson.parseObject(MiniJson.encode(r.json()))["area"], "written back as it was")
        }
    }
}
