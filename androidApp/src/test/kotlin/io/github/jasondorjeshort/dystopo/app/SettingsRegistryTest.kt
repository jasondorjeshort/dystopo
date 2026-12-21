package io.github.jasondorjeshort.dystopo.app

import android.content.SharedPreferences
import io.github.jasondorjeshort.dystopo.app.sync.SettingsSync
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T248: the phone's settings registry changes no stored or synced byte (ADR 0033). A store seeded with a non-default
 * value of every stored key, in the type the app wrote it with, loads into the same `SettingsSync.current()` and
 * `GET /settings` as before the registry (the expected text was captured from `main` at e184b663 by this same test).
 */
class SettingsRegistryTest {
    /** An in-memory [SharedPreferences]: a read in another type than the stored one throws, as Android's does. */
    class FakePrefs(seed: Map<String, Any>) : SharedPreferences {
        val values = LinkedHashMap<String, Any>(seed)
        val writes = ArrayList<Pair<String, Any?>>()
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key]?.let { it as String } ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = values[key]?.let { it as Int } ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key]?.let { it as Long } ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key]?.let { it as Float } ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key]?.let { it as Boolean } ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private fun put(k: String, v: Any?) = apply { writes += k to v; if (v == null) values.remove(k) else values[k] = v }
            override fun putString(key: String, value: String?) = put(key, value)
            override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values)
            override fun putInt(key: String, value: Int) = put(key, value)
            override fun putLong(key: String, value: Long) = put(key, value)
            override fun putFloat(key: String, value: Float) = put(key, value)
            override fun putBoolean(key: String, value: Boolean) = put(key, value)
            override fun remove(key: String) = put(key, null)
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    /** Every key the app stores, in its stored type, each away from its default. */
    private val seed: Map<String, Any> = linkedMapOf(
        "textScale" to 1.4f, "units" to "m", "unitsSource" to "user", "warmup" to false, "server" to "",
        "map.hillshade" to "multi", "map.night" to "true", "map.trails" to "false", "map.contourInterval" to "50",
        "onlineCacheMb" to 2048L, "contourCacheMb" to 512L, "pinnedCacheMb" to 4096L, "cacheBudgetMb" to 8192L, "tripCorridorM" to 500,
        "routeSnapM" to 450, "debugFixedPort" to true, "navStaleS" to 60, "navStartM" to 3000, "navSnoozeMin" to 20,
        "mapOrientation" to "facing", "navSpeech" to true,
        "paceStandard" to true, "paceFit" to "1;hike:1.0734,2.8029,-0.0575,5,22788,0.057", "paceSince" to 1_790_000_000_000L,
        "turnDeadline" to "17:45", "turnMarginMin" to 45, "turnTypedTime" to "17:45",
        "trackActivity" to "bike", "trackProfile.bike" to "acc=20;autopause=1;net=0;interval=2000",
        "readoutBarometerMode" to "never", "readout.foot.speed" to "shown=1;pace=1;damping=high;pm=0;knots=0",
        "mapControls" to 3, "recenterZoom" to 16, "orientationLock" to true,
        "readoutBar" to false, "climbWindow" to 300, "pressureFallWarning" to "fewer",
        "waterAlongRoute" to false, "waterSpoken" to true, "viewRange" to 100, "timeEstimateForm" to "one",
        "shadeSpoken" to "always", "estimatePosition" to false, "showDivergence" to false,
        "tripDetailsOpen" to true, // T278
        "recordAskActivity" to false, // T263
        "drivePreference" to "quick", // T282
        "skyPlot" to "north", // T307
        "horizonSatellites" to false, "horizonPeaks" to false, "horizonSun" to false, // T308
        // T311
        "aircraft" to true, "aircraftRefreshS" to 30, "aircraftAirports" to "codes",
        // end T311
        "horizonFlights" to false, "skyRange" to "overhead", // T312
        "aircraftRouteLines" to "all", // T314
        "panoramaSteering" to "follow", // T330
        "pressureUnit" to "inhg", // T337
        "mapFlights" to false, // T364
        "coordinateFormat" to "utm", // T388
        "horizonTowns" to false, // T419
        "volumeKeysZoom" to true, // T471
        "keepMapsUpToDate" to "tap", "backgroundUpdatesMb" to 250, // T443d
        "panoramaCamera" to true, // T497 (per device, not synced)
        "skyPeakNames" to "more", // T515
        "busyRoads" to "prefer", // T526
        "skyWater" to false, // T548
        "aircraftDistanceKm" to 100, // T530
    )

    /** Maps sorted at every depth, so the text does not depend on insertion order. */
    private fun canon(v: Any?): String = when (v) {
        is Map<*, *> -> v.entries.sortedBy { it.key.toString() }.joinToString(", ", "{", "}") { "${it.key}=${canon(it.value)}" }
        is List<*> -> v.joinToString(", ", "[", "]") { canon(it) }
        else -> v.toString()
    }

    private val locale = java.util.Locale.getDefault()

    @BeforeTest
    fun usLocale() = java.util.Locale.setDefault(java.util.Locale.US) // the units before a choice follow the locale

    @AfterTest
    fun reset() {
        java.util.Locale.setDefault(locale)
        AppSettings.load(FakePrefs(mapOf("server" to "", "cacheBudgetMb" to io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan.DEFAULT_MB)))
    }

    /**
     * T257 (ADR 0033: keys added, none changed): the readout's pressure, GPS accuracy and fix age entries add
     * `app.readout.<activity>.<entry>` for each of six activities and three entries in `GET /settings`' `readout` map;
     * the snapshot predates them, so they are taken out before the comparison and checked on their own.
     */
    private val t257Entries = listOf("pressure", "accuracy", "fixAge")

    // T278 (ADR 0033: one key added, per device): `tripDetailsOpen` in `GET /settings` is taken out too, checked on its own.
    // T263 (ADR 0033: one key added, synced): `recordAskActivity` and `app.recordAskActivity` too.
    // T282 (ADR 0033: one key added, synced): `drivePreference` and `app.drivePreference` too.
    // T307 (ADR 0033: one key added, synced): `skyPlot` and `app.skyPlot` too.
    // T308 (ADR 0033: three keys added, synced): the Horizon view's toggles, `horizonSatellites`, `horizonPeaks`, `horizonSun`.
    private val t308Keys = listOf("horizonSatellites", "horizonPeaks", "horizonSun")
    // T311
    private val t311Keys = listOf("aircraft", "aircraftRefreshS", "aircraftAirports")
    // end T311
    // T312 (ADR 0033: two keys added, synced): the Horizon view's Flights toggle `horizonFlights` and `skyRange`.
    private val t312Keys = listOf("horizonFlights", "skyRange")
    // end T312
    // T314 (ADR 0033: one key added, synced): Flight tracking: Route lines.
    private val t314Keys = listOf("aircraftRouteLines")
    // end T314
    // T330 (ADR 0033: one key added, synced): Panorama steering.
    private val t330Keys = listOf("panoramaSteering")
    // end T330
    // T337 (ADR 0033: one key added, synced): Pressure units.
    private val t337Keys = listOf("pressureUnit")
    // end T337
    // T346 (ADR 0033: one key added, synced): the scale bar's zoom label, `app.scaleBar.zoom` (no `GET /settings` key).
    private val t346Keys = listOf("scaleBar.zoom")
    // end T346
    // T364 (ADR 0033: one key added, synced): "Show flights" on the map.
    private val t364Keys = listOf("mapFlights")
    // end T364
    // T388 (ADR 0033: one key added, synced): Coordinate format.
    private val t388Keys = listOf("coordinateFormat")
    // end T388
    // T419 (ADR 0033: one key added, synced): the sky views' Towns and cities toggle.
    private val t419Keys = listOf("horizonTowns")
    // T471 (ADR 0033: one key added, synced): Volume keys zoom the map.
    private val t471Keys = listOf("volumeKeysZoom")
    // end T471
    // T443d (ADR 0033: two keys added, synced): Keep offline maps up to date, Background updates up to.
    private val t443dKeys = listOf("keepMapsUpToDate", "backgroundUpdatesMb")
    // end T443d
    // T497 (ADR 0033: one key added, NOT synced; ADR 0083 item 6): the Panorama's Camera switch, per device.
    private val t497Keys = listOf("panoramaCamera")
    // end T497
    // T515 (ADR 0033: one key added, synced): Peak names.
    private val t515Keys = listOf("skyPeakNames")
    // end T515
    // T526 (ADR 0033: one key added, synced): Busy roads.
    private val t526Keys = listOf("busyRoads")
    // end T526
    // T548 (ADR 0033: one key added, synced): Water in the sky views.
    private val t548Keys = listOf("skyWater")
    // end T548
    // T530 (ADR 0033: one key added, synced): Flight tracking: Distance.
    private val t530Keys = listOf("aircraftDistanceKm")
    // end T530
    private val laterKeys = setOf("tripDetailsOpen", "recordAskActivity", "app.recordAskActivity", "drivePreference", "app.drivePreference", "skyPlot", "app.skyPlot") +
        t308Keys + t308Keys.map { "app.$it" } +
        // T311 (ADR 0033: three keys added, synced): Flight tracking, its refresh and airport names.
        t311Keys + t311Keys.map { "app.$it" } +
        // end T311
        // T312
        t312Keys + t312Keys.map { "app.$it" } +
        // end T312
        // T314
        t314Keys + t314Keys.map { "app.$it" } +
        // end T314
        // T330
        t330Keys + t330Keys.map { "app.$it" } +
        // end T330
        // T337
        t337Keys + t337Keys.map { "app.$it" } +
        // end T337
        // T346
        t346Keys.map { "app.$it" } +
        // end T346
        // T364
        t364Keys + t364Keys.map { "app.$it" } +
        // end T364
        // T388
        t388Keys + t388Keys.map { "app.$it" } +
        // end T388
        t419Keys + t419Keys.map { "app.$it" } +
        // T471
        t471Keys + t471Keys.map { "app.$it" } +
        // end T471
        // T443d
        t443dKeys + t443dKeys.map { "app.$it" } +
        // end T443d
        // T497
        t497Keys +
        // end T497
        // T515
        t515Keys + t515Keys.map { "app.$it" } +
        // end T515
        // T526
        t526Keys + t526Keys.map { "app.$it" } +
        // end T526
        // T548
        t548Keys + t548Keys.map { "app.$it" } +
        // end T548
        // T530
        t530Keys + t530Keys.map { "app.$it" }
        // end T530
    private fun beforeT257(m: Map<String, Any?>): Map<String, Any?> =
        m.filterKeys { k -> !(k.startsWith("app.readout.") && t257Entries.any { k.endsWith(".$it") }) && k !in laterKeys }
            .mapValues { (k, v) -> if (k == "readout" && v is Map<*, *>) v.filterKeys { it !in t257Entries } else v }

    private fun t257Synced(): Map<String, Any?> = SettingsSync.current().filterKeys { it !in beforeT257(SettingsSync.current()) }

    @Test
    fun aSeededStoreSyncsAndReportsAsBefore() {
        AppSettings.load(FakePrefs(seed))
        assertEquals(SEEDED_SYNCED, canon(beforeT257(SettingsSync.current())))
        assertEquals(68 + 18 + 1 + 1 + 1 + 3 + 3 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 2 + 1 + 1 + 1 + 1, SettingsSync.current().size, "every synced key, none lost; T257 added 18, T263 one, T282 one, T307 one, T308 three, T311 three, T312 two (T431: one, its flights key folded into mapFlights), T314 one, T330 one, T337 one, T346 one, T364 one, T388 one, T419 one, T471 one, T443d two, T515 one, T526 one, T548 one, T530 one")
        assertEquals(18 + 1 + 1 + 1 + 3 + 3 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 1 + 2 + 1 + 1 + 1 + 1, t257Synced().size) // T443d: two; T515: one; T526: one; T548: one; T530: one
        assertEquals("off", SettingsSync.current()["app.horizonTowns"], "T419: the seeded off syncs as off")
        assertEquals("utm", SettingsSync.current()["app.coordinateFormat"], "T388: the seeded utm syncs as utm")
        assertEquals("off", SettingsSync.current()["app.mapFlights"], "T364: the seeded off syncs as off")
        assertEquals("on", SettingsSync.current()["app.scaleBar.zoom"], "T346: nothing stored, the default (on)")
        assertTrue(t257Synced().filterKeys { it != "app.scaleBar.zoom" && it != "app.recordAskActivity" && it != "app.drivePreference" && it != "app.skyPlot" && it.removePrefix("app.") !in t308Keys && it.removePrefix("app.") !in t311Keys && it.removePrefix("app.") !in t312Keys && it.removePrefix("app.") !in t314Keys && it.removePrefix("app.") !in t330Keys && it.removePrefix("app.") !in t337Keys && it.removePrefix("app.") !in t364Keys && it.removePrefix("app.") !in t388Keys && it.removePrefix("app.") !in t419Keys && it.removePrefix("app.") !in t471Keys && it.removePrefix("app.") !in t443dKeys && it.removePrefix("app.") !in t515Keys && it.removePrefix("app.") !in t526Keys && it.removePrefix("app.") !in t548Keys && it.removePrefix("app.") !in t530Keys }.values.all { it == null }, "nothing stored for the new entries: their defaults")
        assertEquals("all", SettingsSync.current()["app.aircraftRouteLines"], "T314: the seeded all syncs as all")
        assertEquals("follow", SettingsSync.current()["app.panoramaSteering"], "T330: the seeded follow syncs as follow")
        assertEquals("more", SettingsSync.current()["app.skyPeakNames"], "T515: the seeded more syncs as more")
        assertEquals("prefer", SettingsSync.current()["app.busyRoads"], "T526: the seeded prefer syncs as prefer")
        assertEquals("off", SettingsSync.current()["app.skyWater"], "T548: the seeded off syncs as off")
        assertEquals("100", SettingsSync.current()["app.aircraftDistanceKm"], "T530: the seeded 100 syncs as 100")
        assertEquals("inhg", SettingsSync.current()["app.pressureUnit"], "T337: the seeded inhg syncs as inhg")
        assertEquals(listOf("on", "30", "codes"), t311Keys.map { SettingsSync.current()["app.$it"] }, "T311: the seeded Flights settings sync as stored")
        assertEquals(listOf(null, "overhead"), t312Keys.map { SettingsSync.current()["app.$it"] }, "T312: the seeded sky range syncs as stored; T431: the toggle is mapFlights now (both seeded off: off)")
        assertEquals(listOf("off", "off", "off"), t308Keys.map { SettingsSync.current()["app.$it"] }, "T308: the seeded toggles sync as off")
        assertEquals("north", SettingsSync.current()["app.skyPlot"], "T307: the seeded north syncs as north")
        assertEquals("quick", SettingsSync.current()["app.drivePreference"], "T282: the seeded quick syncs as quick")
        assertEquals("off", SettingsSync.current()["app.recordAskActivity"], "T263: the seeded off syncs as off")
        assertEquals(SEEDED_JSON, canon(beforeT257(AppSettings.json())))
    }

    @Test
    fun anEmptyStoreHasTheSameDefaults() {
        val empty = FakePrefs(mapOf("server" to ""))
        AppSettings.load(empty)
        assertEquals(DEFAULT_SYNCED, canon(beforeT257(SettingsSync.current())))
        assertEquals(DEFAULT_JSON, canon(beforeT257(AppSettings.json())))
        @Suppress("UNCHECKED_CAST") val readout = AppSettings.json()["readout"] as Map<String, Any?>
        assertEquals("shown=1;pace=0;damping=medium;pm=0;knots=0", readout["pressure"], "T257: the pressure on by default")
        assertEquals("shown=0;pace=0;damping=medium;pm=0;knots=0", readout["accuracy"])
        assertEquals(listOf<Pair<String, Any?>>("cacheBudgetMb" to 1024L), empty.writes, "loading writes only the budget's migration")
    }

    /** T278: Trip details' open state is a plain per-device key: folded by default, stored, never synced. */
    @Test
    fun tripDetailsOpenIsPerDevice() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(false, AppSettings.json()["tripDetailsOpen"])
        assertTrue(SettingsSync.current().keys.none { "tripDetails" in it }, "not synced")
        AppSettings.load(FakePrefs(seed))
        assertEquals(true, AppSettings.json()["tripDetailsOpen"])
        assertTrue(!AppSettings.TRIP_DETAILS_OPEN.synced)
    }

    /** T263: "Ask which activity when a recording starts": on by default (the owner, 2026-11-11), synced, a row under the activity. */
    @Test
    fun recordAskActivityIsSyncedAndOnByDefault() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(true, AppSettings.recordAskActivity)
        assertEquals(true, AppSettings.json()["recordAskActivity"])
        assertEquals("on", SettingsSync.current()["app.recordAskActivity"])
        assertTrue(AppSettings.RECORD_ASK_ACTIVITY.synced)
        val plan = SettingsSync.plan(mapOf("app.recordAskActivity" to "off"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(false, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(plan.params))[AppSettings.RECORD_ASK_ACTIVITY])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(rows.indexOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.TRACK_ACTIVITY) + 1, rows.indexOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.RECORD_ASK_ACTIVITY))
        assertEquals("Ask which activity when a recording starts", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.RECORD_ASK_ACTIVITY.label)
    }

    /**
     * T282: "Plan drives for" (ADR 0063 Decision 1): least time by default, synced, the Navigation page's last row; a stored value
     * this build does not know (a later `shortest`) reads as least time and is not written back; a synced one is not taken.
     * T285: `fuel` (Least fuel) is the third value: stored, synced and posted like the other two.
     */
    @Test
    fun drivePreferenceReadsAnUnknownValueAsLeastTime() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.TIME, AppSettings.drivePreference)
        assertEquals("time", AppSettings.json()["drivePreference"])
        assertEquals("time", SettingsSync.current()["app.drivePreference"])
        assertTrue(AppSettings.DRIVE_PREFERENCE.synced)
        val later = FakePrefs(mapOf("server" to "", "drivePreference" to "shortest"))
        AppSettings.load(later)
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.TIME, AppSettings.drivePreference)
        assertTrue(later.writes.none { it.first == "drivePreference" }, "not written back: ${later.writes}")
        assertEquals("shortest", later.values["drivePreference"])
        val plan = SettingsSync.plan(mapOf("app.drivePreference" to "quick"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.QUICK, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(plan.params))[AppSettings.DRIVE_PREFERENCE])
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("drivePreference" to "shortest")))
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(rows[rows.size - 8], io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.DRIVE_PREFERENCE, "the page's last row before T307's two (and T312's Sky range, T330's Panorama steering, T515's Peak names, T526's Busy roads, T548's water)")
        assertEquals("Plan drives for", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.DRIVE_PREFERENCE.label)
        assertEquals(listOf("Least time", "Least fuel", "Quicker planning"), io.github.jasondorjeshort.dystopo.app.settings.DRIVE_PREFERENCE_CHOICES.map { it.second })
    }

    /**
     * T307: "Sky plot" (ADR 0044): Follow the phone by default, synced, posted and read back; a stored value this build does
     * not know reads as the default; the Horizon view's link (T308; "GPS status" before) and the setting are the
     * Navigation page's last two rows.
     */
    @Test
    fun skyPlotFollowsThePhoneByDefault() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.PHONE, AppSettings.skyPlot)
        assertEquals("phone", AppSettings.json()["skyPlot"])
        assertEquals("phone", SettingsSync.current()["app.skyPlot"])
        assertTrue(AppSettings.SKY_PLOT.synced)
        val later = FakePrefs(mapOf("server" to "", "skyPlot" to "south"))
        AppSettings.load(later)
        assertEquals(io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.PHONE, AppSettings.skyPlot)
        assertTrue(later.writes.none { it.first == "skyPlot" })
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("skyPlot" to "north")))
        assertEquals(io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.NORTH, posted[AppSettings.SKY_PLOT])
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("skyPlot" to "south")))
        val synced = SettingsSync.plan(mapOf("app.skyPlot" to "north"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.NORTH, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))[AppSettings.SKY_PLOT])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.GNSS_STATUS, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_PLOT), rows.takeLast(7).take(2), "T312: Sky range follows them, T330's Panorama steering it, T515's Peak names that, T526's Busy roads, T548's water last")
        assertEquals("Horizon view", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.GNSS_STATUS.label)
        assertEquals(listOf("Follow the phone", "North up"), io.github.jasondorjeshort.dystopo.app.gnss.SKY_PLOT_CHOICES.map { it.second })
    }

    /**
     * T308: the Horizon view's three toggles are on by default, each a synced switch of its own, posted and read back, and
     * [AppSettings.horizonLayers] follows them.
     */
    @Test
    fun theHorizonViewsTogglesAreOnByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.HorizonLayers.DEFAULT, AppSettings.horizonLayers)
        for (k in t308Keys) {
            assertEquals(true, AppSettings.json()[k], k)
            assertEquals("on", SettingsSync.current()["app.$k"], k)
        }
        assertTrue(listOf(AppSettings.HORIZON_SATELLITES, AppSettings.HORIZON_PEAKS, AppSettings.HORIZON_SUN).all { it.synced })
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("horizonSatellites" to "0")))
        assertEquals(false, posted[AppSettings.HORIZON_SATELLITES])
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.HorizonLayers(satellites = false), AppSettings.horizonLayers)
        assertEquals(AppSettings.HORIZON_PEAKS, AppSettings.horizonLayer(io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.PEAKS))
        val synced = SettingsSync.plan(mapOf("app.horizonSun" to "off"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(false, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))[AppSettings.HORIZON_SUN])
    }

    /** T419: Towns and cities on by default, synced, posted off and read back, the layer's setting. */
    @Test
    fun theTownsToggleIsOnByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertTrue(AppSettings.horizonLayers.towns)
        assertEquals("on", SettingsSync.current()["app.horizonTowns"])
        assertEquals(true, AppSettings.json()["horizonTowns"])
        assertTrue(AppSettings.HORIZON_TOWNS.synced)
        assertEquals(AppSettings.HORIZON_TOWNS, AppSettings.horizonLayer(io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.TOWNS))
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("horizonTowns" to "0")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertTrue(!AppSettings.horizonLayers.towns)
        val synced = SettingsSync.plan(mapOf("app.horizonTowns" to "on"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(true, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))[AppSettings.HORIZON_TOWNS])
    }

    // T312
    /** T312: the Flights toggle (on) and Sky range (All) by default, both synced; a sky range this build does not know reads as All. */
    @Test
    fun theFlightsToggleAndSkyRangeDefaultAndSync() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertTrue(AppSettings.horizonLayers.flights)
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.SkyRange.ALL, AppSettings.skyRange)
        assertEquals(null, SettingsSync.current()["app.horizonFlights"], "T431: one show key for flights, mapFlights")
        assertEquals("all", SettingsSync.current()["app.skyRange"])
        assertEquals("all", AppSettings.json()["skyRange"])
        assertEquals(AppSettings.MAP_FLIGHTS, AppSettings.horizonLayer(io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.FLIGHTS), "T431: the sky views' button flips the map's key")
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("horizonFlights" to "0")), "T431: the old key is gone")
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("skyRange" to "near", "mapFlights" to "0")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.SkyRange.NEAR, AppSettings.skyRange)
        assertTrue(!AppSettings.horizonLayers.flights)
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("skyRange" to "far")))
        AppSettings.load(FakePrefs(mapOf("server" to "", "skyRange" to "far")))
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.SkyRange.ALL, AppSettings.skyRange)
        val synced = SettingsSync.plan(mapOf("app.skyRange" to "overhead"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.SkyRange.OVERHEAD, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))[AppSettings.SKY_RANGE])
    }
    // end T312

    /** T285: Least fuel is stored, read back, synced and posted (the guard of T284 is gone). */
    @Test
    fun leastFuelIsTheThirdValue() {
        val stored = FakePrefs(mapOf("server" to "", "drivePreference" to "fuel"))
        AppSettings.load(stored)
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL, AppSettings.drivePreference)
        assertEquals("fuel", AppSettings.json()["drivePreference"])
        assertEquals("fuel", SettingsSync.current()["app.drivePreference"])
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("drivePreference" to "fuel")))
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL, posted[AppSettings.DRIVE_PREFERENCE])
        val synced = SettingsSync.plan(mapOf("app.drivePreference" to "fuel"), emptyMap(), SettingsRoutes.KEYS)
        assertEquals(io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))[AppSettings.DRIVE_PREFERENCE])
        val p = FakePrefs(mapOf("server" to ""))
        AppSettings.load(p)
        AppSettings.set(AppSettings.DRIVE_PREFERENCE, io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL)
        assertEquals("fuel", p.values["drivePreference"])
        val line = io.github.jasondorjeshort.dystopo.app.settings.DRIVE_PREFERENCE_CHOICES.first { it.first == io.github.jasondorjeshort.dystopo.routing.DrivePreference.FUEL }.third
        assertEquals("Favours steady roads and fewer climbs and turns. An estimate for an average car; it can take longer.", line)
    }

    @Test
    fun aChangeIsStoredUnderItsKeyInItsType() {
        val p = FakePrefs(seed)
        AppSettings.load(p)
        for (s in AppSettings.PLAIN) {
            // T250: a setting is stored under its store key (its key unless its stored type changed, ADR 0033).
            assertTrue(s.storeKey in seed, "the seed holds ${s.storeKey}, so the snapshot covers it")
            p.writes.clear()
            @Suppress("UNCHECKED_CAST")
            AppSettings.set(s as Setting<Any>, s.value)
            assertEquals(listOf(s.storeKey), p.writes.map { it.first }, "${s.key}: one write, under its own key")
            assertEquals(seed.getValue(s.storeKey)::class, p.writes.single().second!!::class, "${s.key}: stored in the type it always had")
            assertEquals(seed.getValue(s.storeKey), p.values[s.storeKey], "${s.key}: the same stored value back")
        }
    }

    @Test
    fun everyLineReadsItsOwnValuesAndNamesItsKey() {
        AppSettings.load(FakePrefs(seed))
        val keys = AppSettings.PLAIN.map { it.key }
        assertEquals(keys.toSet().size, keys.size, "one line per key")
        assertTrue(keys.none { it in SettingsRoutes.COMPOSITE_KEYS }, "a key is plain or composite, not both")
        assertEquals(SettingsRoutes.COMPOSITE_KEYS + keys, SettingsRoutes.KEYS)
        for (s in AppSettings.PLAIN) {
            @Suppress("UNCHECKED_CAST") val t = s as Setting<Any>
            for (v in listOf(t.default, t.value)) {
                // What a pull hands to POST /settings' parser (the synced value), and what GET /settings shows, both read back.
                assertEquals(v, assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf(s.key to t.syncValue(v))))[t], "${s.key} from ${t.syncValue(v)}")
                assertEquals(v, t.parse(t.jsonValue(v)), "${s.key} from ${t.jsonValue(v)}")
            }
            val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf(s.key to "nonsense")))
            assertTrue(s.key in refused.message, "the 400 names ${s.key}: ${refused.message}")
        }
    }

    /**
     * T250 (ADR 0033): a store from before T250 holds T161's barometer switch as a boolean under `readoutBarometer`; it
     * loads as Automatic (on) or Never (off), written under `readoutBarometerMode` with the old key removed, and syncs and
     * reports as the seeded store with the new key does (`app.readoutBarometer` `off`, as before T250).
     */
    @Test
    fun theOldBarometerSwitchMigratesToTheMode() {
        val old = FakePrefs(seed - "readoutBarometerMode" + ("readoutBarometer" to false))
        AppSettings.load(old)
        assertEquals(io.github.jasondorjeshort.dystopo.readout.BarometerMode.NEVER, AppSettings.barometerMode)
        assertEquals(listOf<Pair<String, Any?>>("readoutBarometerMode" to "never", "readoutBarometer" to null), old.writes.filter { it.first.startsWith("readoutBarometer") })
        assertEquals("never", old.values["readoutBarometerMode"])
        assertTrue("readoutBarometer" !in old.values)
        assertEquals(SEEDED_SYNCED, canon(beforeT257(SettingsSync.current())))
        assertEquals(SEEDED_JSON, canon(beforeT257(AppSettings.json())))
        val on = FakePrefs(mapOf("server" to "", "readoutBarometer" to true))
        AppSettings.load(on)
        assertEquals(io.github.jasondorjeshort.dystopo.readout.BarometerMode.AUTO, AppSettings.barometerMode)
        assertEquals("auto", on.values["readoutBarometerMode"])
        assertEquals("on", SettingsSync.current()["app.readoutBarometer"])
        // A store that has the mode keeps it whatever an old key says.
        val both = FakePrefs(mapOf("server" to "", "readoutBarometer" to false, "readoutBarometerMode" to "always"))
        AppSettings.load(both)
        assertEquals(io.github.jasondorjeshort.dystopo.readout.BarometerMode.ALWAYS, AppSettings.barometerMode)
        assertEquals("always", SettingsSync.current()["app.readoutBarometer"], "Always syncs as always; a build before T250 skips it")
    }

    @Test
    fun aRequestMadeInCodeCarriesItsSettings() {
        val ok = SettingsRoutes.Parsed.Ok.of(AppSettings.NAV_SPEECH, true).and(AppSettings.TURN_MARGIN_MIN, 45)
        assertEquals(true, ok[AppSettings.NAV_SPEECH])
        assertEquals(45, ok[AppSettings.TURN_MARGIN_MIN])
        assertEquals(null, ok[AppSettings.WATER_SPOKEN])
        assertEquals(setOf("navSpeech", "turnMarginMin"), ok.plain.keys.map { it.key }.toSet())
    }

    private companion object {
        private const val SEEDED_SYNCED = """{app.climbWindow=300, app.estimatePosition=off, app.map.airportGates=true, app.map.boundaries=true, app.map.contourInterval=50, app.map.contourLabels=normal, app.map.drainage=false, app.map.hillshade=multi, app.map.hillshadeIntensity=1.0, app.map.landcover=true, app.map.night=on, app.map.pois=true, app.map.slope=off, app.map.trails=false, app.map.water=true, app.mapControls=3, app.navSpeech=on, app.orientationLock=on, app.paceFit=1;hike:1.0734,2.8029,-0.0575,5,22788,0.057, app.paceSince=1790000000000, app.paceStandard=on, app.pressureFallWarning=fewer, app.readout.air.climb=null, app.readout.air.course=null, app.readout.air.elevation=null, app.readout.air.speed=null, app.readout.bike.climb=null, app.readout.bike.course=null, app.readout.bike.elevation=null, app.readout.bike.speed=null, app.readout.boat.climb=null, app.readout.boat.course=null, app.readout.boat.elevation=null, app.readout.boat.speed=null, app.readout.foot.climb=null, app.readout.foot.course=null, app.readout.foot.elevation=null, app.readout.foot.speed=shown=1;pace=1;damping=high;pm=0;knots=0, app.readout.rail.climb=null, app.readout.rail.course=null, app.readout.rail.elevation=null, app.readout.rail.speed=null, app.readout.road.climb=null, app.readout.road.course=null, app.readout.road.elevation=null, app.readout.road.speed=null, app.readoutBar=off, app.readoutBarometer=off, app.recenterZoom=16, app.scaleBar.both=off, app.shadeSpoken=always, app.showDivergence=off, app.textScale=1.4, app.timeEstimateForm=one, app.trackActivity=bike, app.trackProfile.air=null, app.trackProfile.bike=acc=20;autopause=1;net=0;interval=2000, app.trackProfile.boat=null, app.trackProfile.foot=null, app.trackProfile.rail=null, app.trackProfile.road=null, app.tripCorridorM=500, app.turnDeadline=17:45, app.turnMarginMin=45, app.units=m, app.viewRange=100, app.waterAlongRoute=off, app.waterSpoken=on}"""
        private const val SEEDED_JSON = """{airportGates=true, baseTextScale=1.35, boundaries=true, cacheBudgetMb=8192, climbWindow=300, contourCacheMb=512, contourInterval=50, contourIntervalChoices=[auto, 2, 5, 10, 20, 25, 50, 100, 200, 250], contourIntervalUnits=m, contourLabels=normal, debugFixedPort=true, drainage=false, estimatePosition=false, hillshade=multi, hillshadeIntensity=1.0, landcover=true, mapControls=3, navSnoozeMin=20, navSpeech=true, navStaleS=60, navStartM=3000, night=on, onlineCacheMb=2048, orientationLock=true, paceFit=1;hike:1.0734,2.8029,-0.0575,5,22788,0.057, paceSince=1790000000000, paceStandard=true, pinnedCacheMb=4096, pois=true, pressureFallWarning=fewer, readout={climb=shown=0;pace=0;damping=medium;pm=0;knots=0, course=shown=1;pace=0;damping=medium;pm=0;knots=0, elevation=shown=1;pace=0;damping=medium;pm=0;knots=0, speed=shown=1;pace=0;damping=medium;pm=0;knots=0}, readoutBar=false, readoutBarometer=never, readoutStored={readout.foot.speed=shown=1;pace=1;damping=high;pm=0;knots=0}, recenterZoom=16, routeSnapM=450, routeSnapRange=[50, 1000], server=, shadeSpoken=always, shadeTiles=true, showDivergence=false, slope=off, slopeChoices=[off, avalanche, steepness], textScale=1.4, textScaleRange=[0.5, 3.0], timeEstimateForm=one, trackActivity=bike, trackProfile={accuracyM=20.0, activity=bike, autoPause=true, intervalS=2.0, networkFallback=false, value=acc=20;autopause=1;net=0;interval=2000}, trackProfiles={air={accuracyM=null, activity=air, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=none;autopause=0;net=1;interval=1000}, bike={accuracyM=20.0, activity=bike, autoPause=true, intervalS=2.0, networkFallback=false, stored=acc=20;autopause=1;net=0;interval=2000, value=acc=20;autopause=1;net=0;interval=2000}, boat={accuracyM=50.0, activity=boat, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=50;autopause=0;net=1;interval=1000}, foot={accuracyM=50.0, activity=foot, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=50;autopause=0;net=1;interval=1000}, rail={accuracyM=100.0, activity=rail, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=100;autopause=0;net=1;interval=1000}, road={accuracyM=100.0, activity=road, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=100;autopause=0;net=1;interval=1000}}, trails=false, tripCorridorM=500, turnDeadline=17:45, turnMarginMin=45, units=m, unitsSet=true, unitsSource=user, viewRange=100, warmup=false, water=true, waterAlongRoute=false, waterSpoken=true}"""
        private const val DEFAULT_SYNCED = """{app.climbWindow=60, app.estimatePosition=on, app.map.airportGates=true, app.map.boundaries=true, app.map.contourInterval=auto, app.map.contourLabels=normal, app.map.drainage=false, app.map.hillshade=single, app.map.hillshadeIntensity=1.0, app.map.landcover=true, app.map.night=off, app.map.pois=true, app.map.slope=off, app.map.trails=true, app.map.water=true, app.mapControls=1, app.navSpeech=off, app.orientationLock=off, app.paceFit=, app.paceSince=0, app.paceStandard=off, app.pressureFallWarning=standard, app.readout.air.climb=null, app.readout.air.course=null, app.readout.air.elevation=null, app.readout.air.speed=null, app.readout.bike.climb=null, app.readout.bike.course=null, app.readout.bike.elevation=null, app.readout.bike.speed=null, app.readout.boat.climb=null, app.readout.boat.course=null, app.readout.boat.elevation=null, app.readout.boat.speed=null, app.readout.foot.climb=null, app.readout.foot.course=null, app.readout.foot.elevation=null, app.readout.foot.speed=null, app.readout.rail.climb=null, app.readout.rail.course=null, app.readout.rail.elevation=null, app.readout.rail.speed=null, app.readout.road.climb=null, app.readout.road.course=null, app.readout.road.elevation=null, app.readout.road.speed=null, app.readoutBar=on, app.readoutBarometer=on, app.recenterZoom=14, app.scaleBar.both=off, app.shadeSpoken=hot, app.showDivergence=on, app.textScale=1.0, app.timeEstimateForm=range, app.trackActivity=foot, app.trackProfile.air=null, app.trackProfile.bike=null, app.trackProfile.boat=null, app.trackProfile.foot=null, app.trackProfile.rail=null, app.trackProfile.road=null, app.tripCorridorM=1000, app.turnDeadline=sunset, app.turnMarginMin=30, app.units=null, app.viewRange=30, app.waterAlongRoute=on, app.waterSpoken=off}"""
        private const val DEFAULT_JSON = """{airportGates=true, baseTextScale=1.35, boundaries=true, cacheBudgetMb=1024, climbWindow=60, contourCacheMb=1024, contourInterval=auto, contourIntervalChoices=[auto, 10, 20, 40, 50, 80, 100, 200, 250, 500, 1000], contourIntervalUnits=ft, contourLabels=normal, debugFixedPort=false, drainage=false, estimatePosition=true, hillshade=single, hillshadeIntensity=1.0, landcover=true, mapControls=1, navSnoozeMin=10, navSpeech=false, navStaleS=30, navStartM=2000, night=off, onlineCacheMb=1024, orientationLock=false, paceFit=, paceSince=0, paceStandard=false, pinnedCacheMb=2048, pois=true, pressureFallWarning=standard, readout={climb=shown=1;pace=0;damping=medium;pm=0;knots=0, course=shown=0;pace=0;damping=medium;pm=0;knots=0, elevation=shown=1;pace=0;damping=medium;pm=0;knots=0, speed=shown=0;pace=0;damping=medium;pm=0;knots=0}, readoutBar=true, readoutBarometer=auto, readoutStored={}, recenterZoom=14, routeSnapM=300, routeSnapRange=[50, 1000], server=, shadeSpoken=hot, shadeTiles=false, showDivergence=true, slope=off, slopeChoices=[off, avalanche, steepness], textScale=1.0, textScaleRange=[0.5, 3.0], timeEstimateForm=range, trackActivity=foot, trackProfile={accuracyM=50.0, activity=foot, autoPause=false, intervalS=1.0, networkFallback=true, value=acc=50;autopause=0;net=1;interval=1000}, trackProfiles={air={accuracyM=null, activity=air, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=none;autopause=0;net=1;interval=1000}, bike={accuracyM=50.0, activity=bike, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=50;autopause=0;net=1;interval=1000}, boat={accuracyM=50.0, activity=boat, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=50;autopause=0;net=1;interval=1000}, foot={accuracyM=50.0, activity=foot, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=50;autopause=0;net=1;interval=1000}, rail={accuracyM=100.0, activity=rail, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=100;autopause=0;net=1;interval=1000}, road={accuracyM=100.0, activity=road, autoPause=false, intervalS=1.0, networkFallback=true, stored=null, value=acc=100;autopause=0;net=1;interval=1000}}, trails=true, tripCorridorM=1000, turnDeadline=sunset, turnMarginMin=30, units=ft, unitsSet=false, unitsSource=locale default (not set yet), viewRange=30, warmup=true, water=true, waterAlongRoute=true, waterSpoken=false}"""
    }

    // T311
    /**
     * T311: Flight tracking is off by default, its refresh 20 s and airport names "both"; each synced, posted and read back;
     * a refresh outside the choices is refused with the key named; the three rows are the Map page's last.
     */
    @Test
    fun flightTrackingIsOffByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(false, AppSettings.AIRCRAFT.value)
        assertEquals(20, AppSettings.AIRCRAFT_REFRESH_S.value)
        assertEquals(io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.BOTH, AppSettings.AIRCRAFT_AIRPORTS.value)
        assertEquals(listOf("off", "20", "both"), t311Keys.map { SettingsSync.current()["app.$it"] })
        assertTrue(listOf(AppSettings.AIRCRAFT, AppSettings.AIRCRAFT_REFRESH_S, AppSettings.AIRCRAFT_AIRPORTS).all { it.synced })
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("aircraft" to "1", "aircraftRefreshS" to "60", "aircraftAirports" to "cities")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(true, AppSettings.AIRCRAFT.value)
        assertEquals(60, AppSettings.AIRCRAFT_REFRESH_S.value)
        assertEquals(io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.CITIES, AppSettings.AIRCRAFT_AIRPORTS.value)
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("aircraftRefreshS" to "15")))
        assertTrue("aircraftRefreshS" in refused.message, refused.message)
        // T316: 2 and 3 minutes accepted, posted and synced; 15 still refused (above).
        for (v in listOf(120, 180)) {
            val ok = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("aircraftRefreshS" to "$v")), "T316: $v accepted")
            assertEquals(v, ok[AppSettings.AIRCRAFT_REFRESH_S])
            val viaSync = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.aircraftRefreshS" to "$v"), emptyMap(), SettingsRoutes.KEYS).params))
            assertEquals(v, viaSync[AppSettings.AIRCRAFT_REFRESH_S], "T316: $v through sync")
        }
        assertTrue("120, 180" in refused.message, refused.message)
        val synced = SettingsSync.plan(mapOf("app.aircraft" to "off", "app.aircraftRefreshS" to "10"), emptyMap(), SettingsRoutes.KEYS)
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(synced.params))
        assertEquals(false, back[AppSettings.AIRCRAFT])
        assertEquals(10, back[AppSettings.AIRCRAFT_REFRESH_S])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.DATA) // T370: on Data and storage
        assertEquals(listOf("Flight tracking", "Flight tracking: Refresh", "Flight tracking: Airport names"), rows.filter { it.since == "T311" }.map { it.label })
        assertEquals(rows.indexOfFirst { it.since == "T311" } + 3, rows.indexOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.AIRCRAFT_ROUTE_LINES), "T314's row right after them")
    }

    /**
     * T314: Flight tracking: Route lines is `selected` by default (today's behaviour), synced, posted and read back; a value
     * other than selected or all is refused with the key named; its row is the Map page's last.
     */
    @Test
    fun routeLinesAreSelectedByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.SELECTED, AppSettings.AIRCRAFT_ROUTE_LINES.value)
        assertEquals("selected", SettingsSync.current()["app.aircraftRouteLines"])
        assertTrue(AppSettings.AIRCRAFT_ROUTE_LINES.synced)
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("aircraftRouteLines" to "all")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.ALL, AppSettings.AIRCRAFT_ROUTE_LINES.value)
        assertEquals("all", AppSettings.json()["aircraftRouteLines"])
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("aircraftRouteLines" to "some")))
        assertTrue("aircraftRouteLines" in refused.message, refused.message)
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.aircraftRouteLines" to "selected"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.SELECTED, back[AppSettings.AIRCRAFT_ROUTE_LINES])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.DATA) // T370: on Data and storage
        assertEquals("Flight tracking: Route lines", rows[rows.size - 2].label) // T530: Distance under it, last
    }
    // end T311

    // T330
    /**
     * T330: Panorama steering is `drag` by default, synced, posted and read back; a value other than drag or follow is
     * refused with the key named, and one stored that this build does not know reads as drag; its row stands right under
     * Sky range, the page's last.
     */
    @Test
    fun panoramaSteeringIsDragByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.DRAG, AppSettings.panoramaSteering)
        assertEquals("drag", SettingsSync.current()["app.panoramaSteering"])
        assertTrue(AppSettings.PANORAMA_STEERING.synced)
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("panoramaSteering" to "follow")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.FOLLOW, AppSettings.panoramaSteering)
        assertEquals("follow", AppSettings.json()["panoramaSteering"])
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("panoramaSteering" to "tilt")))
        assertTrue("panoramaSteering" in refused.message, refused.message)
        AppSettings.load(FakePrefs(mapOf("server" to "", "panoramaSteering" to "camera")))
        assertEquals(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.DRAG, AppSettings.panoramaSteering)
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.panoramaSteering" to "follow"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.FOLLOW, back[AppSettings.PANORAMA_STEERING])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_RANGE, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.PANORAMA_STEERING), rows.takeLast(5).take(2)) // T515: Peak names under it; T526: Busy roads under that; T548: water last
        assertEquals(listOf("Drag", "Follow phone"), io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.entries.map { it.label })
    }

    /** T330 (choice (a)): Follow only with a sensor; a synced follow on a phone with none acts as Drag. */
    @Test
    fun followNeedsAnAttitudeSensor() {
        val s = io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering
        assertTrue(s.follows(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.FOLLOW, sensor = true))
        assertTrue(!s.follows(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.FOLLOW, sensor = false))
        assertTrue(!s.follows(io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.DRAG, sensor = true))
    }
    // end T330

    // T337
    /**
     * T337: Pressure units is mbar for a fresh install, for one that saved feet (it read inHg before T337) and for one that
     * saved metres (hPa before): ADR 0022's regional seeding does not reach it. Synced, posted and read back (the symbols
     * too); a value outside the four is refused with the key named, and one stored that this build does not know reads as
     * mbar. Its row stands right under Units.
     */
    @Test
    fun pressureUnitIsMbarForEveryInstall() {
        val mbar = io.github.jasondorjeshort.dystopo.render.PressureUnit.MBAR
        for (store in listOf(mapOf<String, Any>("server" to ""), mapOf("server" to "", "units" to "ft", "unitsSource" to "user"), mapOf("server" to "", "units" to "m", "unitsSource" to "pack:rainier"))) {
            val p = FakePrefs(store)
            AppSettings.load(p)
            assertEquals(mbar, AppSettings.pressureUnit, "$store")
            assertEquals("mbar", AppSettings.json()["pressureUnit"], "$store")
            assertEquals("mbar", SettingsSync.current()["app.pressureUnit"], "$store")
            assertTrue(p.writes.none { it.first == "pressureUnit" }, "loading writes no unit: $store")
        }
        AppSettings.load(FakePrefs(mapOf("server" to "", "units" to "ft")))
        assertEquals(io.github.jasondorjeshort.dystopo.render.ContourUnits.FEET, AppSettings.units, "feet stay feet")
        assertTrue(AppSettings.PRESSURE_UNIT.synced)
        for ((raw, want) in listOf("inhg" to "INHG", "inHg" to "INHG", "hPa" to "HPA", "mmhg" to "MMHG", "MBAR" to "MBAR")) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("pressureUnit" to raw)), raw)
            assertEquals(want, posted[AppSettings.PRESSURE_UNIT]!!.name, raw)
        }
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("pressureUnit" to "mmhg")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.render.PressureUnit.MMHG, AppSettings.pressureUnit)
        assertEquals("mmhg", AppSettings.json()["pressureUnit"])
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("pressureUnit" to "psi")))
        assertTrue("pressureUnit" in refused.message, refused.message)
        AppSettings.load(FakePrefs(mapOf("server" to "", "pressureUnit" to "kpa")))
        assertEquals(mbar, AppSettings.pressureUnit)
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.pressureUnit" to "inhg"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.render.PressureUnit.INHG, back[AppSettings.PRESSURE_UNIT])
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.DISPLAY)
        assertEquals(rows.indexOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.UNITS) + 1, rows.indexOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.PRESSURE_UNIT))
        assertEquals("Pressure units", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.PRESSURE_UNIT.label)
    }
    // end T337

    // T364
    /**
     * T364: "Show flights" (`mapFlights`) is on by default, synced as `app.mapFlights` `on`/`off`, posted and read back, and
     * through sync; a value other than a switch's is refused with the key named. Its row is drawn in Map options
     * (`MapOptionsSection`) while Flight tracking is on, and the Flight tracking rows stay where they were (T370 moves them).
     */
    @Test
    fun showFlightsIsOnByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(true, AppSettings.MAP_FLIGHTS.value)
        assertEquals("on", SettingsSync.current()["app.mapFlights"])
        assertTrue(AppSettings.MAP_FLIGHTS.synced)
        assertEquals("mapFlights", AppSettings.KEY_MAP_FLIGHTS)
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("mapFlights" to "0")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(false, AppSettings.MAP_FLIGHTS.value)
        assertEquals(false, AppSettings.json()["mapFlights"])
        assertEquals("off", SettingsSync.current()["app.mapFlights"])
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("mapFlights" to "sometimes")))
        assertTrue("mapFlights" in refused.message, refused.message)
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.mapFlights" to "on"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(true, back[AppSettings.MAP_FLIGHTS])
        AppSettings.load(FakePrefs(mapOf("server" to "", "aircraft" to true)))
        assertEquals(true, AppSettings.MAP_FLIGHTS.value, "tracking on, nothing stored: shown")
        val options = java.io.File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/options/MapOptionsSection.kt").readText()
        assertTrue("val flightsShown = AppSettings.AIRCRAFT.value && AppSettings.MAP_FLIGHTS.value" in options && "OnOff(flightsShown)" in options,
            "T431: the row is drawn in Map options whether or not Flight tracking is on, reading On only while flights show")
        assertEquals("Show flights", io.github.jasondorjeshort.dystopo.app.options.SHOW_FLIGHTS)
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.MAP)
        assertEquals(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SHOW_DIVERGENCE, rows.last { it.since != "T471" }, "T370: the Flight tracking rows moved to Data and storage; Show flights stays in Map options (T471: Volume keys zoom the map after it)")
    }
    // end T364

    // T431
    /**
     * T431 (ADR 0078 §1, ADR 0033): the sky views' old show key `horizonFlights` is folded into `mapFlights` at load, on when
     * either was on (an unset key read as on), and removed from the store.
     */
    @Test
    fun theSkyViewsFlightsKeyFoldsIntoTheOneShowKey() {
        fun load(vararg kv: Pair<String, Any>): FakePrefs = FakePrefs(mapOf<String, Any>("server" to "") + kv).also { AppSettings.load(it) }
        load("mapFlights" to false, "horizonFlights" to false)
        assertEquals(false, AppSettings.MAP_FLIGHTS.value, "both off: off")
        val p = load("mapFlights" to false, "horizonFlights" to true)
        assertEquals(true, AppSettings.MAP_FLIGHTS.value, "the sky views' on wins")
        assertTrue(!p.contains("horizonFlights"), "the old key is removed")
        assertEquals(true, p.getBoolean("mapFlights", false), "and the result stored")
        load("mapFlights" to true, "horizonFlights" to false)
        assertEquals(true, AppSettings.MAP_FLIGHTS.value, "the map's on wins")
        load("horizonFlights" to false)
        assertEquals(true, AppSettings.MAP_FLIGHTS.value, "the map's key unset reads on")
        load("mapFlights" to false)
        assertEquals(false, AppSettings.MAP_FLIGHTS.value, "no old key: the map's as stored")
        assertTrue(AppSettings.PLAIN.none { it.key == "horizonFlights" }, "no registry line for the old key")
    }

    /** T431 (ADR 0078 §3): Show flights on while Flight tracking is off turns tracking on too; nothing else does. */
    @Test
    fun showFlightsOnTurnsTrackingOn() {
        val on = SettingsRoutes.Parsed.Ok.of(AppSettings.MAP_FLIGHTS, true)
        assertEquals(true, SettingsRoutes.withTracking(on, trackingOn = false)[AppSettings.AIRCRAFT])
        assertEquals(null, SettingsRoutes.withTracking(on, trackingOn = true)[AppSettings.AIRCRAFT], "tracking already on: untouched")
        assertEquals(null, SettingsRoutes.withTracking(SettingsRoutes.Parsed.Ok.of(AppSettings.MAP_FLIGHTS, false), trackingOn = false)[AppSettings.AIRCRAFT])
        val both = SettingsRoutes.Parsed.Ok.of(AppSettings.MAP_FLIGHTS, true).and(AppSettings.AIRCRAFT, false)
        assertEquals(false, SettingsRoutes.withTracking(both, trackingOn = false)[AppSettings.AIRCRAFT], "a request that sets tracking itself keeps it")
    }

    /**
     * T431 (the verifier's FIX): a sync that brings `mapFlights` on to a phone with Flight tracking off leaves tracking off
     * (a data flow is turned on only by a tap here), and the row reads Off. Only the user's entry points join the two.
     */
    @Test
    fun aSyncedShowFlightsLeavesTrackingOff() {
        AppSettings.load(FakePrefs(mapOf("server" to "", "aircraft" to false, "mapFlights" to false)))
        val pulled = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.mapFlights" to "on"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(true, pulled[AppSettings.MAP_FLIGHTS])
        assertEquals(null, pulled[AppSettings.AIRCRAFT], "the sync's request does not set tracking")
        for ((s, v) in pulled.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(false, AppSettings.AIRCRAFT.value, "Flight tracking stays off after a sync")
        assertEquals(false, AppSettings.AIRCRAFT.value && AppSettings.MAP_FLIGHTS.value, "the Show flights row reads Off")
        val dir = "src/main/kotlin/io/github/jasondorjeshort/dystopo/app/"
        val routes = java.io.File(dir + "SettingsRoutes.kt").readText()
        val applyBody = routes.substringAfter("    fun apply(request: Parsed.Ok) {").substringBefore("    private fun applyNow(")
        assertTrue("withTracking" !in applyBody, "apply (the sync's path) never joins tracking to Show")
        assertTrue("applyByUser(" !in java.io.File(dir + "sync/SettingsSync.kt").readText(), "a sync applies plainly")
        for (f in listOf("aircraft/AircraftLayer.kt", "aircraft/AircraftRoutes.kt", "horizon/HorizonScreen.kt")) {
            assertTrue("applyByUser(" in java.io.File(dir + f).readText(), "$f: the user's entry point joins Show and tracking")
        }
        assertTrue("applyByUser(parsed)" in routes, "POST /settings stands for the user's choice")
    }

    /**
     * T431 (ADR 0078 §4): the Show flights row did not change when tapped because it read its value inside its row's content
     * lambda: the memoized lambda never changed, so the row skipped every recomposition. No Settings row reads a setting
     * inside its On/Off call, and no row keeps a one-time copy of a setting (`remember` without the revision as its key).
     */
    @Test
    fun settingsRowsReadTheirValuesWhereTheyRecompose() {
        val dir = "src/main/kotlin/io/github/jasondorjeshort/dystopo/app/"
        for (f in listOf("options/MapOptionsSection.kt", "firstrun/DirectSourcesRows.kt")) {
            val text = java.io.File(dir + f).readText()
            assertTrue(Regex("""OnOff\(\s*(io\.github\.[\w.]+\.)?AppSettings\.""").find(text) == null, "$f: a row reads a setting inside its On/Off call")
            assertTrue(Regex("""remember \{ mutableStateOf\((OnlineDetail|DirectPrefs|AppSettings)""").find(text) == null, "$f: a row keeps a one-time copy of a setting")
        }
        val pages = java.io.File(dir + "settings/SettingsPages.kt").readText()
        val body = pages.substringAfter("private fun RowContent(").substringBefore("when (row)")
        assertTrue("SettingsUi.revision" in body, "every Settings row reads the revision (Units and Recording: Activity did not)")
    }
    // end T431

    // T388
    /**
     * T388: Coordinate format is decimal degrees for every install, whatever the units or the region (no seeding: the
     * survey found none), synced as `app.coordinateFormat`, posted and read back in each of the four; a value outside them
     * is refused with the key named; a stored value this build does not know (an `mgrs` from a later build) reads as the
     * default, and a synced one is skipped by `POST /settings`' check, so the phone keeps what it had. Its row is the Units
     * and display page's last, after Text size, so no existing manifest order moves.
     */
    @Test
    fun coordinateFormatIsDecimalDegreesForEveryInstallAndSynced() {
        val dd = io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DECIMAL
        for (store in listOf(mapOf<String, Any>("server" to ""), mapOf("server" to "", "units" to "ft", "unitsSource" to "user"), mapOf("server" to "", "units" to "m", "unitsSource" to "pack:rainier"))) {
            val p = FakePrefs(store)
            AppSettings.load(p)
            assertEquals(dd, AppSettings.coordinateFormat, "$store")
            assertEquals("dd", AppSettings.json()["coordinateFormat"], "$store")
            assertEquals("dd", SettingsSync.current()["app.coordinateFormat"], "$store")
            assertTrue(p.writes.none { it.first == "coordinateFormat" }, "loading writes no format: $store")
        }
        java.util.Locale.setDefault(java.util.Locale.UK)
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(dd, AppSettings.coordinateFormat, "not seeded by region")
        assertTrue(AppSettings.COORDINATE_FORMAT.synced)
        for ((raw, want) in listOf("dd" to "DECIMAL", "dm" to "DEGREES_MINUTES", "DMS" to "DMS", " utm " to "UTM")) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("coordinateFormat" to raw)), raw)
            assertEquals(want, posted[AppSettings.COORDINATE_FORMAT]!!.name, raw)
        }
        val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("coordinateFormat" to "dms")))
        for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
        assertEquals(io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DMS, AppSettings.coordinateFormat)
        assertEquals("dms", AppSettings.json()["coordinateFormat"])
        assertEquals("46° 47' 09.6\" N, 121° 44' 06.0\" W", AppSettings.position(46.786, -121.735))
        for (bad in listOf("mgrs", "nad27", "")) {
            val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("coordinateFormat" to bad)), bad)
            assertTrue("coordinateFormat" in refused.message, refused.message)
        }
        AppSettings.load(FakePrefs(mapOf("server" to "", "coordinateFormat" to "mgrs")))
        assertEquals(dd, AppSettings.coordinateFormat, "an unknown stored value reads as the default")
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.coordinateFormat" to "utm"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.UTM, back[AppSettings.COORDINATE_FORMAT])
        val later = SettingsSync.plan(mapOf("app.coordinateFormat" to "mgrs"), emptyMap(), SettingsRoutes.KEYS)
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(later.params), "a synced value this build does not know is refused, so the phone keeps its own")
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.DISPLAY)
        assertEquals(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.COORDINATE_FORMAT, rows.last())
        assertEquals("Coordinate format", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.COORDINATE_FORMAT.label)
    }
    // end T388

    // T497
    /** ADR 0083 item 6: the Camera switch is per device: in `GET /settings`, off by default, stored, never synced. */
    @Test
    fun theCameraSwitchIsPerDeviceAndNeverSynced() {
        val prefs = FakePrefs(mapOf("server" to ""))
        AppSettings.load(prefs)
        assertEquals(false, AppSettings.json()["panoramaCamera"])
        assertTrue(SettingsSync.current().keys.none { it.endsWith("panoramaCamera") }, "not in the synced snapshot")
        AppSettings.set(AppSettings.PANORAMA_CAMERA, true)
        assertEquals(true, AppSettings.json()["panoramaCamera"])
        assertTrue(prefs.writes.any { it.first == "panoramaCamera" }, "stored on the phone: ${prefs.writes}")
        assertTrue(SettingsSync.current().keys.none { it.endsWith("panoramaCamera") }, "still not synced once on")
        AppSettings.set(AppSettings.PANORAMA_CAMERA, false)
    }
    // end T497

    // T515
    /**
     * Peak names (`skyPeakNames`) is `normal` by default, synced, posted and read back; a value other than fewer, normal or
     * more is refused with the key named, one stored that this build does not know reads as normal and a synced one is
     * refused (the phone keeps its own); its row stands right under Panorama steering, the page's last, labelled Peak names.
     */
    @Test
    fun peakNamesIsNormalByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.NameLevel.NORMAL, AppSettings.skyPeakNames)
        assertEquals("normal", SettingsSync.current()["app.skyPeakNames"])
        assertEquals("normal", AppSettings.json()["skyPeakNames"])
        assertTrue(AppSettings.SKY_PEAK_NAMES.synced)
        for ((raw, want) in listOf("fewer" to io.github.jasondorjeshort.dystopo.horizon.NameLevel.FEWER, "more" to io.github.jasondorjeshort.dystopo.horizon.NameLevel.MORE, "normal" to io.github.jasondorjeshort.dystopo.horizon.NameLevel.NORMAL)) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("skyPeakNames" to raw)))
            for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
            assertEquals(want, AppSettings.skyPeakNames)
            assertEquals(raw, AppSettings.json()["skyPeakNames"])
            assertEquals(raw, SettingsSync.current()["app.skyPeakNames"])
        }
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("skyPeakNames" to "off")))
        assertTrue("skyPeakNames" in refused.message, refused.message)
        AppSettings.load(FakePrefs(mapOf("server" to "", "skyPeakNames" to "most")))
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.NameLevel.NORMAL, AppSettings.skyPeakNames, "an unknown stored value reads as the default")
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.skyPeakNames" to "fewer"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.horizon.NameLevel.FEWER, back[AppSettings.SKY_PEAK_NAMES])
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.skyPeakNames" to "most"), emptyMap(), SettingsRoutes.KEYS).params))
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.PANORAMA_STEERING, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_PEAK_NAMES), rows.takeLast(4).take(2)) // T526: Busy roads under it; T548: water under that
        assertEquals("Peak names", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_PEAK_NAMES.label)
        assertEquals(listOf("Fewer", "Normal", "More"), io.github.jasondorjeshort.dystopo.horizon.NameLevel.entries.map { io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.label(it) })
        assertEquals(io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.PEAKS_OFF, io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.reason(peaksOn = false))
        assertEquals(null, io.github.jasondorjeshort.dystopo.app.horizon.PeakNamesText.reason(peaksOn = true))
    }
    // end T515

    // T526
    /**
     * Busy roads (`busyRoads`) is `balanced` by default, synced, posted and read back; a value other than avoid, balanced or
     * prefer is refused with the key named, one stored that this build does not know reads as balanced and a synced one is
     * refused (the phone keeps its own); its row is the Navigation and tracking page's last, under Peak names, labelled Busy
     * roads, with Avoid, Balanced and Prefer.
     */
    @Test
    fun busyRoadsIsBalancedByDefaultAndSynced() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(io.github.jasondorjeshort.dystopo.routing.BusyRoads.BALANCED, AppSettings.busyRoads)
        assertEquals("balanced", SettingsSync.current()["app.busyRoads"])
        assertEquals("balanced", AppSettings.json()["busyRoads"])
        assertTrue(AppSettings.BUSY_ROADS.synced)
        for ((raw, want) in listOf("avoid" to io.github.jasondorjeshort.dystopo.routing.BusyRoads.AVOID, "prefer" to io.github.jasondorjeshort.dystopo.routing.BusyRoads.PREFER, "balanced" to io.github.jasondorjeshort.dystopo.routing.BusyRoads.BALANCED)) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("busyRoads" to raw)))
            for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
            assertEquals(want, AppSettings.busyRoads)
            assertEquals(raw, AppSettings.json()["busyRoads"])
            assertEquals(raw, SettingsSync.current()["app.busyRoads"])
        }
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("busyRoads" to "never")))
        assertTrue("busyRoads" in refused.message, refused.message)
        AppSettings.load(FakePrefs(mapOf("server" to "", "busyRoads" to "shun")))
        assertEquals(io.github.jasondorjeshort.dystopo.routing.BusyRoads.BALANCED, AppSettings.busyRoads, "an unknown stored value reads as the default")
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.busyRoads" to "avoid"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(io.github.jasondorjeshort.dystopo.routing.BusyRoads.AVOID, back[AppSettings.BUSY_ROADS])
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.busyRoads" to "shun"), emptyMap(), SettingsRoutes.KEYS).params))
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_PEAK_NAMES, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.BUSY_ROADS), rows.takeLast(3).take(2)) // T548: water under it
        assertEquals("Busy roads", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.BUSY_ROADS.label)
        assertEquals(listOf("Avoid", "Balanced", "Prefer"), io.github.jasondorjeshort.dystopo.app.settings.BUSY_ROADS_CHOICES.map { it.second })
        assertEquals(io.github.jasondorjeshort.dystopo.routing.BusyRoads.entries.toList(), io.github.jasondorjeshort.dystopo.app.settings.BUSY_ROADS_CHOICES.map { it.first })
    }
    // end T526

    // T548
    /**
     * Water in the sky views (`skyWater`) is on by default, synced, posted and read back, and drives the views' switch
     * (`SkyWater.on`) at load; anything but a switch's value is refused with the key named; its row is the Navigation and
     * tracking page's last, under Busy roads; the line under the Water button names each reason with its lift.
     */
    @Test
    fun skyWaterIsOnByDefaultSyncedAndDrivesTheViews() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(true, AppSettings.skyWater)
        assertEquals(true, io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on)
        assertEquals("on", SettingsSync.current()["app.skyWater"])
        assertEquals(true, AppSettings.json()["skyWater"])
        assertTrue(AppSettings.SKY_WATER.synced)
        for ((raw, want) in listOf("0" to false, "off" to false, "1" to true)) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("skyWater" to raw)))
            for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
            assertEquals(want, AppSettings.skyWater)
            assertEquals(if (want) "on" else "off", SettingsSync.current()["app.skyWater"])
        }
        val refused = assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(mapOf("skyWater" to "lakes")))
        assertTrue("skyWater" in refused.message, refused.message)
        AppSettings.load(FakePrefs(mapOf("server" to "", "skyWater" to false)))
        assertEquals(false, io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on, "the stored off reaches the views at load")
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.skyWater" to "on"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(true, back[AppSettings.SKY_WATER])
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(true, io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on)
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.NAVIGATION)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.BUSY_ROADS, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_WATER), rows.takeLast(2))
        assertEquals("Water in the sky views", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.SKY_WATER.label)
        // The line's cases (ADR 0087 item 7), each with its lift; T546's noMap refined aloft and with the online map paused.
        val t = io.github.jasondorjeshort.dystopo.app.horizon.WaterText
        val sw = io.github.jasondorjeshort.dystopo.app.horizon.SkyWater
        val limit = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.Refusal.LIMIT
        val mobile = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.Refusal.MOBILE_OFF
        assertEquals(sw.REASON_NONE, t.reason(sw.REASON_NONE, aloft = true, paused = limit))
        assertEquals(t.REASON_ALOFT, t.reason(sw.REASON_NO_MAP, aloft = true, paused = limit))
        assertEquals(t.REASON_PAUSED, t.reason(sw.REASON_NO_MAP, aloft = false, paused = mobile))
        assertEquals(sw.REASON_NO_MAP, t.reason(sw.REASON_NO_MAP, aloft = false, paused = null))
        assertEquals(null, t.reason(null, aloft = false, paused = null))
        val km = io.github.jasondorjeshort.dystopo.render.ContourUnits.METERS
        assertEquals("No water in sight within 30.0 km.", t.line(sw.REASON_NONE, 30_000.0, km, null))
        assertEquals("No map here holds water. Download one in Offline maps, or let the phone read the online map in Settings › Sources.", t.line(sw.REASON_NO_MAP, 30_000.0, km, null))
        assertEquals("Online map paused: this session's data limit is reached. Raise it in Settings › Sources.", t.line(t.REASON_PAUSED, 30_000.0, km, limit))
        assertEquals("Online map paused: mobile data is off for it. Turn it on in Settings › Sources.", t.line(t.REASON_PAUSED, 30_000.0, km, mobile))
        assertEquals("In the air, water comes from downloaded maps only, to 120 km. Download a map here, or land.", t.line(t.REASON_ALOFT, 200_000.0, km, null))
        for (r in listOf(null, sw.REASON_OFF, sw.REASON_WAITING)) assertEquals(null, t.line(r, 30_000.0, km, null), "$r: no line")
    }
    // end T548

    // T530
    /**
     * Flight tracking: Distance (`aircraftDistanceKm`) is 50 km by default, synced, posted and read back (Off as 0); a stored
     * value this build does not offer reads as the default; its row is the Data and storage page's last, after Route lines.
     */
    @Test
    fun flightDistanceIs50ByDefaultSyncedAndTheDataPagesLastRow() {
        AppSettings.load(FakePrefs(mapOf("server" to "")))
        assertEquals(50, AppSettings.AIRCRAFT_DISTANCE_KM.value)
        assertEquals("50", SettingsSync.current()["app.aircraftDistanceKm"])
        assertEquals(50, AppSettings.json()["aircraftDistanceKm"])
        for ((raw, want) in listOf("25" to 25, "off" to 0, "200" to 200)) {
            val posted = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(mapOf("aircraftDistanceKm" to raw)))
            for ((s, v) in posted.plain) @Suppress("UNCHECKED_CAST") AppSettings.set(s as Setting<Any>, v)
            assertEquals(want, AppSettings.AIRCRAFT_DISTANCE_KM.value)
            assertEquals("$want", SettingsSync.current()["app.aircraftDistanceKm"])
        }
        AppSettings.load(FakePrefs(mapOf("server" to "", "aircraftDistanceKm" to 70)))
        assertEquals(50, AppSettings.AIRCRAFT_DISTANCE_KM.value, "a value this build does not offer reads as the default")
        val back = assertIs<SettingsRoutes.Parsed.Ok>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.aircraftDistanceKm" to "0"), emptyMap(), SettingsRoutes.KEYS).params))
        assertEquals(0, back[AppSettings.AIRCRAFT_DISTANCE_KM])
        assertIs<SettingsRoutes.Parsed.Error>(SettingsRoutes.parse(SettingsSync.plan(mapOf("app.aircraftDistanceKm" to "70"), emptyMap(), SettingsRoutes.KEYS).params))
        val rows = io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.rows(io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.DATA)
        assertEquals(listOf(io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.AIRCRAFT_ROUTE_LINES, io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.AIRCRAFT_DISTANCE), rows.takeLast(2))
        assertEquals("Flight tracking: Distance", io.github.jasondorjeshort.dystopo.app.settings.SettingsRow.AIRCRAFT_DISTANCE.label)
        AppSettings.load(FakePrefs(mapOf("server" to "")))
    }
    // end T530
}
