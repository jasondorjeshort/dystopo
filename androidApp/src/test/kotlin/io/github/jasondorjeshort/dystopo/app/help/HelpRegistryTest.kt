package io.github.jasondorjeshort.dystopo.app.help

import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T109: the help registry against the screens that show it. The screens name a text by its key, in a [HelpIcon] call
 * or as the `help = "…"` of a row helper; the test reads those references from the app's sources (comments skipped)
 * and checks both ways: every key a screen references has a text, and every text has a key a screen references (no
 * orphan either way). Each text is declared in the same file as its icon, so a removed control takes its text along.
 */
class HelpRegistryTest {
    private val src = File("src/main/kotlin")

    private fun code(f: File): String =
        f.readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ").replace(Regex("//[^\n]*"), " ")

    private val files: List<File> by lazy { src.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList() }

    /** key -> the files whose code shows it (a HelpIcon call with the key, or a row helper's `help = "key"`). */
    private val references: Map<String, Set<String>> by lazy {
        val rx = Regex("""(?:HelpIcon\(\s*|\bhelp\s*=\s*)"([A-Za-z0-9_.]+)"""")
        val out = HashMap<String, MutableSet<String>>()
        for (f in files) for (m in rx.findAll(code(f))) out.getOrPut(m.groupValues[1]) { mutableSetOf() } += f.name
        out
    }

    /** key -> the files that declare its text (`HelpText("key", …)`). */
    private val declarations: Map<String, Set<String>> by lazy {
        val rx = Regex("""HelpText\(\s*"([A-Za-z0-9_.]+)"""")
        val out = HashMap<String, MutableSet<String>>()
        for (f in files) for (m in rx.findAll(code(f))) out.getOrPut(m.groupValues[1]) { mutableSetOf() } += f.name
        out
    }

    private val keys get() = HelpRegistry.all.map { it.key }

    @Test
    fun everyKeyTheScreensReferenceHasText() {
        assertTrue(references.isNotEmpty(), "no HelpIcon references found under $src")
        val missing = references.keys - keys.toSet()
        assertTrue(missing.isEmpty(), "screens reference help keys with no text: $missing (files ${missing.map { references[it] }})")
    }

    @Test
    fun everyTextHasAKeyOnAScreen() {
        val orphans = keys.toSet() - references.keys
        assertTrue(orphans.isEmpty(), "help texts no screen shows: $orphans (remove them with their control)")
        assertEquals(keys.size, keys.toSet().size, "a help key is declared twice: $keys")
        // Every declared text is in the registry (a list declared but not gathered would be an orphan of another kind).
        assertEquals(declarations.keys.sorted(), keys.sorted())
    }

    @Test
    fun eachTextSitsInTheFileOfItsIcon() {
        for (h in HelpRegistry.all) {
            val declared = declarations[h.key].orEmpty()
            assertEquals(1, declared.size, "${h.key} is declared in $declared")
            assertTrue(
                declared.single() in references[h.key].orEmpty(),
                "${h.key}'s text is in ${declared.single()} but its icon is in ${references[h.key]}: keep the text next to the control",
            )
        }
    }

    @Test
    fun theFirstPlacementsAreAllThere() {
        // The task's list (T109): every Map options row, the Offline areas sheet, the Settings rows that need it
        // (Sources, mobile data and its limit, units, text size, the navigation thresholds, sync and sharing), the
        // track bar and the long-press menu.
        val want = listOf(
            "map.hillshade", "map.intensity", "map.slope", "map.slopeLegend", "map.contours", "map.contourLabels",
            "map.layers", "map.night", "map.scaleBar",
            "areas.offline", "areas.corridor",
            "settings.sources", "direct.mobileData", "direct.sessionLimit", "settings.units", "settings.textSize",
            "settings.routeSnap", "settings.navStale", "settings.navSnooze", "settings.syncStatus", "settings.share",
            "settings.warmup",
            "tracks.bar", "longPress.menu",
            // T115 (T109's follow-up): the Storage screen's budget heading and rows.
            "storage.budget", "storage.packs", "storage.online", "storage.pinned", "storage.derived", "storage.sources",
            // T122: the navigation card, its lost-fix line and its off-route banner.
            "nav.card", "nav.fixLost", "nav.offRoute",
            // T126: the spoken directions row.
            "settings.navSpeech",
            // T174: the drainage row of Map options.
            "map.drainage",
            // T230: the airport gates row.
            "map.airportGates",
            // T164: the route times row.
            "settings.pace",
            // T163: the turn-around clock's line on the navigation card and its two settings rows.
            "nav.turnAround", "settings.turnDeadline", "settings.turnMargin",
            // T172: the recording rows.
            "settings.trackActivity", "settings.trackAccuracy", "settings.trackAutoPause", "settings.trackFallback",
            "settings.trackInterval", "settings.trackBattery",
            // T161: the readout rows.
            "settings.readoutSpeed", "settings.readoutClimb", "settings.readoutCourse", "settings.readoutElevation",
            "settings.readoutBarometer",
            // T257: the extended readout row.
            "settings.readoutExtended",
            // T176: the position button's rows.
            "settings.mapControls", "settings.recenterZoom", "settings.orientationLock",
            // T177: the readout bar's rows.
            "settings.readoutBar", "settings.climbWindow",
            // T188: the Shade row of Map options and the long-press card's sun line.
            "map.shade", "longPress.sun",
            // T178: the pressure-fall warning's row.
            "settings.pressureFallWarning",
            // T187: water along the route and its spoken line.
            "settings.waterAlongRoute", "settings.waterSpoken",
            // T182: the viewshed's range, and its Map options row.
            "settings.viewRange", "map.viewshed",
            // T183: the printed sheet's row.
            "settings.printSheet",
            // T184: the route card's time as a range or one number.
            "settings.timeEstimateForm",
            // T193: the terrain sunset choice of the Turn back by row.
            "settings.turnTerrain",
            // end T193
            // T194: the spoken terrain shade line.
            "settings.shadeSpoken",
            // end T194
            // T203: the terrain estimate's switch.
            "settings.estimatePosition",
            // end T203
            // T197: Set my height now.
            "settings.setHeight",
            // end T197
            // T196: the pressure warning card's way down.
            "readout.wayDown",
            // end T196
            // T210: the glance view.
            "readout.glance",
            // end T210
            // T209: the route card's start-time line.
            "route.bestStart",
            // end T209
            // T276: the route card's Walk and Hike chips.
            "route.kind",
            // end T276
            // T213: the trail disagreements' switch and the long-press card's lines.
            "settings.showDivergence", "longPress.divergence",
            // end T213
            // T251: the marks on the map.
            "map.marks",
            // end T251
            // T252: the recording panel's turn-back chip.
            "tracks.turnBack",
            // end T252
            // T260: the gaps in a track.
            "tracks.gaps",
            // end T260
            // T255: the search box's line over a view with map tiles only.
            "search.offlineMap",
            // end T255
            // T262: the Tracks and routes screen.
            "tracks.list",
            // end T262
            // T277: the track profile panel.
            "tracks.profile",
            // end T277
            // T278: the route card's Trip details row.
            "route.tripDetails",
            // end T278
            // T263: the activity chip's picker and the ask setting.
            "activity.chip", "settings.recordAskActivity",
            // end T263
            // T282: Plan drives for.
            "settings.drivePreference",
            // end T282
            // T307: the GPS view, its check and its sky plot, and the two settings rows.
            "settings.gnssStatus", "settings.skyPlot", "gnss.view", "gnss.check", "gnss.skyPlot",
            // end T307
            // T308: the Horizon view, its Peaks and its Sun.
            "horizon.view", "horizon.peaks", "horizon.sun",
            // end T308
            // T311: the Flights rows and the flight card.
            "settings.aircraft", "settings.aircraftRefresh", "settings.aircraftAirports", "flights.card",
            // end T311
            // T312: Sky range and the Horizon view's Flights.
            "settings.skyRange", "horizon.flights",
            // end T312
            // T408: the Horizon view looking down.
            "horizon.look",
            "horizon.height", // T533
            // end T408
            // T314: Flight tracking: Route lines.
            "settings.aircraftRouteLines",
            // end T314
            // T326: the Panorama view and its Peaks.
            "panorama.view", "panorama.peaks",
            // end T326
            // T327: the Panorama's Sun and Flights.
            "panorama.sun", "panorama.flights",
            // end T327
            // T330: Panorama steering.
            "settings.panoramaSteering",
            // end T330
            // T333: the recording panel's weak-signal line.
            "tracks.weakSignal",
            // end T333
            // T337: Pressure units.
            "settings.pressureUnit",
            // end T337
            // T346: Show zoom level.
            "map.zoomLabel",
            // end T346
            // T342: an offline map's "Use on this phone".
            "areas.useOnPhone",
            // end T342
            // T344: the List view.
            "list.view",
            // end T344
            // T341: More detail from online.
            "direct.onlineDetail",
            // end T341
            // T361: an offline map's "Start here".
            "areas.startHere",
            // end T361
            // T364: Show flights.
            "map.flights",
            // end T364
            // T369: the public map source's cap on a download.
            "direct.downloadCap",
            // end T369
            // T360: the coverage panel.
            "online.coverage",
            // end T360
            // T386: a saved area's Detail sheet.
            "areas.detail",
            // end T386
            // T383: each kind of mark the long-press card names.
            "map.marks.track", "map.marks.trip", "map.marks.route", "map.marks.water", "map.marks.nav", "map.marks.search",
            "map.marks.viewshed", "map.marks.wayDown",
            // end T383
            // T510: the current view's mark.
            "map.marks.view",
            // end T510
            // T388: Coordinate format.
            "settings.coordinateFormat",
            // end T388
            // T380: the kept folder's row on Tracks and routes.
            "tracks.keptFolder",
            // end T380
            // T419: the sky views' Towns and cities section.
            "horizon.towns",
            // T471: Volume keys zoom the map.
            "settings.volumeKeysZoom",
            // end T471
            // T443d: the Storage screen's two refresh rows.
            "storage.keepUpToDate", "storage.backgroundUpdates",
            // end T443d
            // T479: the compact route card's approximate line and the chips' ? on a drive.
            "route.approximate", "route.drive",
            // end T479
            // T480: the expanded route card's line naming the closed road a route avoided.
            "route.avoided",
            // end T480
            // T502: the trail's grade line under Trip details.
            "route.grade",
            // end T502
            // T507: the Summits list and a track's summits on Tracks and routes.
            "tracks.summits",
            // end T507
            // T515: Peak names.
            "settings.skyPeakNames",
            // end T515
            // T526: Busy roads.
            "settings.busyRoads",
            // end T526
            // T548: Water in the sky views.
            "settings.skyWater",
            // end T548
            // T530: Flight tracking: Distance.
            "settings.aircraftDistance",
            // end T530
        )
        assertEquals(want.sorted(), keys.sorted())
        assertEquals(setOf("StorageScreen.kt"), references["storage.pinned"])
        assertEquals(setOf("MapOptionsSection.kt"), references["map.slope"])
        assertEquals(setOf("LongPressMenu.kt"), references["longPress.menu"])
        assertEquals(setOf("DirectSourcesRows.kt"), references["direct.mobileData"])
        assertEquals(setOf("NavOverlay.kt"), references["nav.offRoute"])
        assertEquals("navigating, off the route", HelpRegistry.byKey("nav.offRoute")!!.needs)
    }

    // T515
    /** Peak names' help says what each level does and that the Peaks button hides them; T503's search finds it for `peak`. */
    @Test
    fun thePeakNamesHelpSaysEachLevelAndTheOffSwitch() {
        val t = HelpRegistry.byKey("settings.skyPeakNames")!!.text(ContourUnits.FEET)
        for (w in listOf("Fewer", "Normal", "More", "Peaks button")) assertTrue(w in t, "Peak names' help names $w: $t")
        assertEquals("Peak names", HelpRegistry.byKey("settings.skyPeakNames")!!.title)
    }
    // end T515

    // T526
    /** Busy roads' help names its three levels and says drives are not affected; T503's search finds it for `traffic`. */
    @Test
    fun theBusyRoadsHelpSaysEachLevel() {
        val h = HelpRegistry.byKey("settings.busyRoads")!!
        val t = h.text(ContourUnits.FEET)
        for (w in listOf("Avoid", "Balanced", "Prefer", "Drives are not affected")) assertTrue(w in t, "Busy roads' help names $w: $t")
        assertEquals("Busy roads", h.title)
        assertTrue("traffic" in h.keywords, "${h.keywords}")
    }
    // end T526

    // T548
    /** Water in the sky views' help names the views and its button; T503's search finds it for `lake` and `river`. */
    @Test
    fun theSkyWaterHelpNamesTheViewsAndTheButton() {
        val h = HelpRegistry.byKey("settings.skyWater")!!
        val t = h.text(ContourUnits.FEET)
        for (w in listOf("Panorama", "Horizon view", "Water button", "nothing more is downloaded")) assertTrue(w in t, "the water help names $w: $t")
        assertEquals("Water in the sky views", h.title)
        assertTrue("lake" in h.keywords && "river" in h.keywords, "${h.keywords}")
    }
    // end T548

    // T530
    /** Flight tracking: Distance's help says the refresh still runs, the settle, the floor, the allowance and Off; found for `planes`. */
    @Test
    fun theFlightDistanceHelpSaysTheRuleAndOff() {
        val h = HelpRegistry.byKey("settings.aircraftDistance")!!
        val t = h.text(ContourUnits.FEET)
        for (w in listOf("refresh", "2 seconds", "10 seconds", "allowance", "Off")) assertTrue(w in t, "the distance help names $w: $t")
        assertEquals("Flight tracking: Distance", h.title)
        assertTrue("planes" in h.keywords && "aircraft" in h.keywords, "${h.keywords}")
    }
    // end T530

    @Test
    fun theCoverageHelpSaysWhatADownloadedAreaAnswers() { // T574: it said an area "has no trails to route on", untrue since T432
        assertEquals(
            "Search and routes work in offline maps and in the areas you downloaded. An area at Less detail has fewer places and lacks some paths; at Main roads only it serves " +
                "long drives alone. Where you only viewed the map, search may find some places, but routes do not work. Tap Download this area on the map.",
            HelpRegistry.byKey("search.offlineMap")!!.text(ContourUnits.METERS),
        )
        // Areas have routing too, so a map the budget never clears is named by what its row reads.
        for (k in listOf("areas.offline", "storage.packs")) HelpRegistry.byKey(k)!!.text(ContourUnits.METERS).let { t -> assertTrue("Never cleared" in t && "with routing" !in t, "$k: $t") }
    }

    @Test
    fun eachTextIsOneShortParagraph() {
        for (u in ContourUnits.entries) for (h in HelpRegistry.all) {
            val t = h.text(u)
            assertTrue(h.title.isNotBlank() && h.placed.isNotBlank(), "${h.key}: title and placement")
            assertFalse('\n' in t, "${h.key}: one paragraph")
            assertTrue(t.length in 60..330, "${h.key}: ${t.length} characters (one short paragraph)")
            assertTrue(t.trimEnd().endsWith("."), "${h.key}: ends with a full stop")
            assertFalse("  " in t, "${h.key}: a double space")
        }
    }

    @Test
    fun noOtherProductNames() {
        // The names tools/user-text-check.py checks (CLAUDE.md > Rules); that script also scans these literals.
        val names = File("../tools/user-text-names.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(names.size > 10)
        for (u in ContourUnits.entries) for (h in HelpRegistry.all) for (n in names) {
            val rx = Regex("(?<![A-Za-z0-9])" + n.split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) } + "(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
            assertFalse(rx.containsMatchIn(h.title + " " + h.text(u)), "${h.key} names $n")
        }
    }

    @Test
    fun distancesFollowTheUnitsSetting() {
        // One text in both units: the trip corridor's width, 1 km by default (T130; T75's 500 m before) through UnitFormat.
        val corridor = HelpRegistry.byKey("areas.corridor")!!
        assertTrue("0.6 mi each side" in corridor.text(ContourUnits.FEET), corridor.text(ContourUnits.FEET))
        assertTrue(UnitFormat.distance(1000.0, ContourUnits.METERS) + " each side" in corridor.text(ContourUnits.METERS), corridor.text(ContourUnits.METERS))
        assertTrue("miles" in HelpRegistry.byKey("settings.units")!!.text(ContourUnits.FEET))
        assertTrue("kilometres" in HelpRegistry.byKey("settings.units")!!.text(ContourUnits.METERS))
        // And no text shows a number in the other system's units.
        val metric = Regex("""\d\s?(m|km)\b""")
        val imperial = Regex("""\d\s?(ft|mi)\b""")
        for (h in HelpRegistry.all) {
            assertFalse(metric.containsMatchIn(h.text(ContourUnits.FEET)), "${h.key} in feet: ${h.text(ContourUnits.FEET)}")
            assertFalse(imperial.containsMatchIn(h.text(ContourUnits.METERS)), "${h.key} in metres: ${h.text(ContourUnits.METERS)}")
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun getHelpListsEveryKeyWithTextAndPlace() {
        val body = MiniJson.parseObject(JsonWriter.write(HelpRegistry.json(ContourUnits.METERS)))
        val help = body["help"] as List<Map<String, Any?>>
        assertEquals(keys, help.map { it["key"] })
        assertEquals(keys.size.toDouble(), (body["count"] as Number).toDouble())
        assertEquals("meters", body["units"])
        for (h in help) {
            assertTrue((h["text"] as String).isNotBlank() && (h["placed"] as String).isNotBlank() && (h["title"] as String).isNotBlank(), "$h")
            assertEquals(false, h["onScreen"], "nothing is composed in a unit test")
        }
        assertEquals("hillshade on", help.first { it["key"] == "map.intensity" }["needs"])
    }

    @Test
    fun placementsNameScreensAsMessagesDo() {
        // T115: the settings groups are sections in Screens, so a placement reads "Settings › Map options › Hillshade" and is
        // checked like a message (ScreenNamesTest); before, placements used ">" to stay out of that check.
        var refs = 0
        for (h in HelpRegistry.all) {
            assertFalse(" > " in h.placed, "${h.key}: '${h.placed}' (use › as messages do)")
            for (ref in io.github.jasondorjeshort.dystopo.app.firstrun.ScreenRefs.find(h.placed)) {
                refs++
                assertEquals(null, io.github.jasondorjeshort.dystopo.app.firstrun.ScreenRefs.problem(ref), "${h.key}: '${h.placed}'")
            }
        }
        assertTrue(refs >= 25, "expected the settings, storage and areas placements to name screens ($refs)")
        assertEquals("Settings › Map options › Hillshade", HelpRegistry.byKey("map.hillshade")!!.placed)
        assertEquals("Settings › Data and storage › Storage › Cache budget", HelpRegistry.byKey("storage.budget")!!.placed)
    }

    @Test
    fun closeTakesBackOnlyWhatOpenBroughtUp() {
        // T115 (T109's follow-up): POST /help/close closes what POST /help/open brought up for the icon and is still open.
        val none = HelpScreens(settings = false, settingsGroup = null, areas = false, trackBar = false, longPress = false, storage = false)
        val mapPage = none.copy(settings = true, settingsGroup = "map")
        assertEquals(listOf(HelpScreens.SETTINGS), none.opened(mapPage))
        assertEquals(listOf(HelpScreens.SETTINGS_PAGE), none.copy(settings = true, settingsGroup = "data").opened(mapPage))
        assertEquals(emptyList(), mapPage.opened(mapPage), "a sheet already open on that page stays")
        assertEquals(listOf(HelpScreens.AREAS, HelpScreens.LONG_PRESS), none.opened(none.copy(areas = true, longPress = true)))
        // Opened by /help/open, then the user moved on: the sheet is closed already and the Storage screen is theirs.
        val shown = listOf(HelpScreens.SETTINGS)
        assertEquals(emptyList(), HelpScreens.toClose(none, shown, none.copy(storage = true)))
        assertEquals(shown, HelpScreens.toClose(none, shown, mapPage))
        // Open before the first /help/open: never closed.
        assertEquals(emptyList(), HelpScreens.toClose(none.copy(trackBar = true), listOf(HelpScreens.TRACK_BAR), none.copy(trackBar = true)))
    }

    @Test
    fun openAndClose() {
        HelpUi.open("map.slope")
        assertEquals("map.slope", HelpUi.openKey)
        HelpUi.close()
        assertEquals(null, HelpUi.openKey)
        assertEquals(null, HelpUi.popup)
    }

    // T218: POST /help/close takes back the glance view that POST /help/open brought up, and the start line's help states its number.
    @Test
    fun closeTakesBackTheGlanceViewOpenOpened() {
        val none = HelpScreens(settings = false, settingsGroup = null, areas = false, trackBar = false, longPress = false, storage = false)
        val open = none.copy(glance = true)
        assertEquals(listOf(HelpScreens.GLANCE), none.opened(open))
        assertEquals(listOf(HelpScreens.GLANCE), HelpScreens.toClose(none, listOf(HelpScreens.GLANCE), open))
        assertEquals(emptyList(), HelpScreens.toClose(open, listOf(HelpScreens.GLANCE), open), "open before the first /help/open: stays")
    }

    @Test
    fun theStartLinesHelpStatesTheStartByRule() {
        val text = HelpRegistry.byKey("route.bestStart")!!.text(io.github.jasondorjeshort.dystopo.render.ContourUnits.METERS)
        assertTrue("within ${io.github.jasondorjeshort.dystopo.routing.BestStart.START_BY_WITHIN_MIN / 60} hours" in text, text)
    }
    // end T218

    // T321: the Horizon view's help names its two new ways to another place: the switch with a place selected, and a peak's "View from here".
    @Test
    fun theHorizonHelpNamesTheWaysToAnotherPlace() {
        for (u in ContourUnits.entries) {
            val view = HelpRegistry.byKey("horizon.view")!!.text(u)
            assertTrue("Sky from here" in view && "Horizon with a place selected on the map" in view, view)
            val peaks = HelpRegistry.byKey("horizon.peaks")!!.text(u)
            assertTrue(io.github.jasondorjeshort.dystopo.app.horizon.HorizonText.VIEW_FROM_HERE in peaks, peaks)
        }
    }
    // end T321

    // T333: the weak-signal line's help says when it shows and what a tap does.
    @Test
    fun theWeakSignalHelpSaysWhenAndWhere() {
        for (u in ContourUnits.entries) {
            val t = HelpRegistry.byKey("tracks.weakSignal")!!.text(u)
            assertTrue("five minutes" in t && "Horizon view" in t && "once a recording" in t, t)
        }
        assertEquals("GPS signal unusually weak", io.github.jasondorjeshort.dystopo.app.tracking.WEAK_SIGNAL_LINE)
    }
    // end T333

    // T331: the Panorama's help says how Follow phone steers and that a drag there adjusts the compass, with Reset.
    @Test
    fun thePanoramaHelpNamesTheCompassAdjustment() {
        for (u in ContourUnits.entries) {
            val view = HelpRegistry.byKey("panorama.view")!!.text(u)
            assertTrue("Follow phone" in view && "adjust the compass" in view && "Reset" in view, view)
        }
    }
    // end T331

    // T342: an offline map's "Use on this phone" says what off does and that it can be undone (R2's words).
    @Test
    fun theUseOnThisPhoneHelpSaysOffKeepsTheMap() {
        val h = HelpRegistry.byKey(io.github.jasondorjeshort.dystopo.app.areas.USE_ON_PHONE_KEY)!!
        assertEquals("Use on this phone", h.title)
        assertEquals("Turn off to stop the app using this map without deleting it. You can turn it on again at any time.", h.text(ContourUnits.METERS))
        assertEquals("Off: not used. Still stored, still counts toward the limit.", io.github.jasondorjeshort.dystopo.app.areas.OFF_LINE)
    }
    // end T342

    // T344: the Panorama's sections moved to the List view with their texts (keys kept); the Panorama keeps its own.
    @Test
    fun theListViewCarriesTheSectionsHelp() {
        for (k in listOf("list.view", "panorama.peaks", "panorama.sun", "panorama.flights")) assertEquals(setOf("SkyListScreen.kt"), references[k], k)
        assertEquals(setOf("PanoramaScreen.kt"), references["panorama.view"])
        assertTrue(HelpRegistry.byKey("panorama.peaks")!!.placed.contains("the switch's List"))
    }
    // end T344

    // T341: More detail from online sits beside Mobile data, with ADR 0066's words.
    @Test
    fun theMoreDetailFromOnlineHelpSaysWhatOffDoes() {
        val h = HelpRegistry.byKey("direct.onlineDetail")!!
        assertEquals("More detail from online", h.title)
        assertEquals(io.github.jasondorjeshort.dystopo.app.firstrun.ONLINE_DETAIL_HELP, h.text(ContourUnits.METERS))
        assertTrue(h.text(ContourUnits.METERS).contains("Off: the phone shows what it holds"))
        assertEquals(setOf("DirectSourcesRows.kt"), references["direct.onlineDetail"])
    }
    // end T341

    // T363: the readout bar's and the glance view's help say what the "?" mark is and where its reason is.
    @Test
    fun theReadoutHelpSaysWhereTheReasonIs() {
        for (u in ContourUnits.entries) {
            val bar = HelpRegistry.byKey("settings.readoutBar")!!.text(u)
            assertTrue("\"?\"" in bar && "tap the bar to see why" in bar, bar)
            val glance = HelpRegistry.byKey("readout.glance")!!.text(u)
            assertTrue("A line under a value says why" in glance && "in the last minute" in glance, glance)
        }
    }
    // end T363

    // T361: Start here's help says where the app opens and which map wins a tie, beside the row's switch on Offline maps.
    @Test
    fun theStartHereHelpSaysWhereTheAppOpensAndWhoWinsATie() {
        val h = HelpRegistry.byKey(io.github.jasondorjeshort.dystopo.app.areas.START_HERE_KEY)!!
        assertEquals("Start here", h.title)
        val t = h.text(ContourUnits.METERS)
        assertTrue("The app opens on the map you start here" in t && "in the same detail, this one is shown" in t && "more detailed" in t, t)
        assertEquals(setOf("AreasScreen.kt"), references["areas.startHere"])
    }
    // end T361

    // T386: the Detail sheet's help says the shape stays, what less and more do, and that search finds fewer places at less.
    @Test
    fun theDetailHelpSaysTheShapeStaysAndWhatEachWayDoes() {
        val h = HelpRegistry.byKey(io.github.jasondorjeshort.dystopo.app.areas.DETAIL_HELP_KEY)!!
        assertEquals("Detail", h.title)
        val t = h.text(ContourUnits.METERS)
        assertTrue("keeps its shape" in t && "frees space" in t && "only what it adds, now or later" in t && "fewer places" in t, t)
        assertEquals(setOf("AreasScreen.kt"), references["areas.detail"])
    }
    // end T386

    // T383: every mark the long-press card names has its kind's help in the registry, beside its line in MapMarks.kt.
    @Test
    fun everyMarkHasItsKindsHelp() {
        val marks = io.github.jasondorjeshort.dystopo.app.tracking.MapMarks.ALL
        val helps = marks.mapNotNull { it.help }.toSet()
        for (k in helps) assertTrue(HelpRegistry.byKey(k) != null, "mark help $k has no text")
        val kinds = keys.filter { it.startsWith("map.marks.") }.toSet()
        assertEquals(kinds, helps - "map.marks", "map.marks.* texts no mark uses, or marks with no text")
        for (k in kinds) assertEquals(setOf("MapMarks.kt"), references[k], k)
        assertTrue(HelpRegistry.byKey("map.marks.water")!!.text(ContourUnits.METERS).startsWith("Blue marks"))
    }
    // end T383

    // T388: the Coordinate format help names WGS 84 once and shows Paradise in each of the four formats, as the app prints it.
    @Test
    fun theCoordinateFormatHelpNamesTheDatumOnceAndShowsEachFormat() {
        val h = HelpRegistry.byKey("settings.coordinateFormat")!!
        assertEquals("Coordinate format", h.title)
        val t = h.text(ContourUnits.FEET)
        assertEquals(1, Regex("WGS 84").findAll(t).count(), t)
        for (f in io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.entries) assertTrue(f.format(46.786, -121.735) in t, "$f: $t")
        assertFalse("MGRS" in t || "NAD" in t, t)
    }
    // end T388

    // T380: the kept folder's help says how files are named, where routes go, what a rename and a delete do, and that a hidden one keeps its file.
    @Test
    fun theKeptFolderHelpSaysTheLayout() {
        val h = HelpRegistry.byKey("tracks.keptFolder")!!
        assertEquals("Keep a folder", h.title)
        val t = h.text(ContourUnits.METERS)
        assertTrue("date and time" in t && "routes" in t && "renames the file" in t && "keeps its file" in t && "overwritten" in t && "Stop keeping" in t, t)
        assertEquals(setOf("TracksScreen.kt"), references["tracks.keptFolder"])
    }
    // end T380
}
