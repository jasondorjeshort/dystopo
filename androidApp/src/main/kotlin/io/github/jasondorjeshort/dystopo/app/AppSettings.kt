package io.github.jasondorjeshort.dystopo.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import io.github.jasondorjeshort.dystopo.app.tracking.RecordingProfiles
import io.github.jasondorjeshort.dystopo.maplibre.MapLibreStyle
import io.github.jasondorjeshort.dystopo.model.Activity
import io.github.jasondorjeshort.dystopo.model.ActivityProfile
import io.github.jasondorjeshort.dystopo.maplibre.MapOptions
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitPreference
import java.util.Locale

/**
 * User settings, persisted in app preferences. [load] runs once in [DystopoApp.onCreate]; until then the
 * defaults apply. Reads are lock-free; whoever changes a value rebuilds what depends on it
 * ([SettingsRoutes] reloads the style or the tile service).
 *
 * - [textScale]: multiplier on label and marker sizes.
 * - [unitPreference]: feet or metres (docs/PLANNING.md › Units). Unset on a fresh install; seeded once from
 *   the home area (the first pack opened, else the first location fix) through [seedUnits], and after that
 *   changed only by the user. Contour tiles, the style, track stats, the profile and search results all
 *   follow [units].
 * - [warmup]: background contour warm-up after install, pack switch or reload (T35), on by default.
 * - [mapOptions] (T47): hillshade, slope, contour interval and labels, layer toggles, night; one
 *   preference per [MapOptions.KEYS] entry (`map.<key>`), in the spelling `GET /settings` reports.
 */
object AppSettings {
    private const val PREFS = "dystopo-settings"
    private const val KEY_TEXT_SCALE = "textScale"
    private const val KEY_SERVER = "server"

    /** The server a debug build on the emulator uses until one is set: `devtool serve --live` on the host (10.0.2.2). */
    const val EMULATOR_DEBUG_SERVER = "http://10.0.2.2:8765"
    private const val KEY_UNITS = "units"
    private const val KEY_UNITS_SOURCE = "unitsSource"
    private const val KEY_WARMUP = "warmup"
    private const val MAP_PREFIX = "map." // T47

    @Volatile private var prefs: SharedPreferences? = null

    /** Multiplier on every label and marker size (1.0 = default), within [MapLibreStyle.MIN_TEXT_SCALE]..[MapLibreStyle.MAX_TEXT_SCALE]. */
    @Volatile var textScale: Double = 1.0
        private set

    @Volatile var unitPreference: UnitPreference = UnitPreference()
        private set

    @Volatile var warmup: Boolean = true
        private set

    /** T47: the map options; [MapOptions] defaults until the user changes them. */
    @Volatile var mapOptions: MapOptions = MapOptions()
        private set

    /** The units everything shows: the preference, or (unset, nothing to seed from yet) the device locale's habit. */
    val units: ContourUnits get() = unitPreference.effective(localeUnits())

    private fun localeUnits(): ContourUnits =
        if (Locale.getDefault().country in setOf("US", "LR", "MM")) ContourUnits.FEET else ContourUnits.METERS

    fun load(context: Context) = load(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    /** T248: [load] from a store (a test passes an in-memory one, `SettingsRegistryTest`). */
    internal fun load(p: SharedPreferences) {
        prefs = p
        for (s in PLAIN) s.load(p) // T248: every plain setting, before what reads them (the pace fit below)
        migrateBarometer(p) // T250: T161's on/off switch to the three-valued mode
        migrateFlights(p) // T431: the sky views' show key folded into the one show key for flights
        applySkyWater(redraw = false) // T548: the sky views' water layer follows the stored setting
        // Stored as a Float; round so 1.6 reads back as 1.6, not 1.600000023841858.
        textScale = MapLibreStyle.clampTextScale(Math.round(p.getFloat(KEY_TEXT_SCALE, 1.0f) * 1000.0) / 1000.0)
        unitPreference = UnitPreference(
            p.getString(KEY_UNITS, null)?.let { runCatching { ContourUnits.parse(it) }.getOrNull() },
            p.getString(KEY_UNITS_SOURCE, null),
        )
        warmup = p.getBoolean(KEY_WARMUP, true)
        mapOptions = loadMapOptions(p)
        server = p.getString(KEY_SERVER, null) ?: defaultServer()
        loadCaches(p) // T41
        mapOrientation = p.getString(KEY_MAP_ORIENTATION, null) ?: "north-up" // T100
        // T164: the fits the router reads (the fit and its switch are plain settings, loaded above).
        io.github.jasondorjeshort.dystopo.app.routing.PaceSettings.activate()
        // T163
        turnDeadline = p.getString(KEY_TURN_DEADLINE, null)?.let { io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.parse(it)?.value } ?: io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.DEFAULT
        // T172
        trackProfiles = Activity.entries.mapNotNull { a -> p.getString(RecordingProfiles.key(a), null)?.let { v -> RecordingProfiles.parseValue(a, v)?.let { a to it } } }.toMap()
        // T161
        readoutEntries = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.KEYS.mapNotNull { k ->
            val (a, e) = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.ofKey(k)!!
            p.getString(k, null)?.let { v -> io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.parseValue(a, e, v)?.let { k to it } }
        }.toMap()
    }

    // ---- T164: route times fitted to the user's tracks (routing/PaceSettings); all three synced (sync/SettingsSync) ----

    /** "Use the standard estimate": routes keep the standard model even with a fit (off by default: the fit is used once ready). */
    val paceStandard: Boolean get() = PACE_STANDARD.value

    /** The fit as its synced value ([io.github.jasondorjeshort.dystopo.routing.PaceFits.encode]); "" for none yet. */
    val paceFit: String get() = PACE_FIT.value

    /** Reset: only tracks started at or after this count (epoch ms; 0 all tracks). */
    val paceSince: Long get() = PACE_SINCE.value

    // ---- T163: the turn-around clock (nav/TurnAround): what it counts to and the margin; synced (sync/SettingsSync) ----

    private const val KEY_TURN_DEADLINE = "turnDeadline"
    private const val KEY_TURN_TYPED = "turnTypedTime"

    /** `sunset` (the default), `civil` or a typed `HH:MM` ([io.github.jasondorjeshort.dystopo.nav.DeadlineSetting]); never off. */
    @Volatile var turnDeadline: String = io.github.jasondorjeshort.dystopo.nav.DeadlineSetting.DEFAULT
        private set

    /** Minutes to be out before the deadline (default 30, 0 to 240). */
    val turnMarginMin: Int get() = TURN_MARGIN_MIN.value

    /** The last time typed for the deadline (this phone only), so A time I type offers it again after sunset was chosen. */
    val turnTypedTime: String get() = prefs?.getString(KEY_TURN_TYPED, null) ?: "18:00"

    /** The deadline, and a typed time also as [turnTypedTime] (a composite: two stored keys, one synced). */
    fun setTurnDeadline(deadline: String) {
        turnDeadline = deadline
        prefs?.edit()?.apply {
            putString(KEY_TURN_DEADLINE, deadline)
            if (':' in deadline) putString(KEY_TURN_TYPED, deadline)
        }?.apply()
    }

    // ---- T172: the recording activity remembered for the next Record, and one profile value per activity (tracking/ActivityPicker); synced ----

    /**
     * The activity the picker marks and a recording with none given starts with (T161's readout reads it too). T263: the
     * app's current activity, its mode: the map's activity chip shows and changes it, and a new route's travel mode
     * follows it ([io.github.jasondorjeshort.dystopo.app.activity.ActivityMode]).
     */
    val trackActivity: Activity get() = TRACK_ACTIVITY.value

    /** T263: Record asks which activity (the picker), else starts with [trackActivity] at once. */
    const val KEY_RECORD_ASK_ACTIVITY = "recordAskActivity"
    val recordAskActivity: Boolean get() = RECORD_ASK_ACTIVITY.value

    /** The stored choices per activity ([RecordingProfiles.encode]'s form); an activity missing has its defaults. */
    @Volatile var trackProfiles: Map<Activity, String> = emptyMap()
        private set

    /** Stores [a]'s choices ([value] already checked by [RecordingProfiles.parseValue]; null: back to the defaults). */
    fun setTrackProfile(a: Activity, value: String?) {
        trackProfiles = if (value == null) trackProfiles - a else trackProfiles + (a to value)
        prefs?.edit()?.apply { if (value == null) remove(RecordingProfiles.key(a)) else putString(RecordingProfiles.key(a), value) }?.apply()
    }

    /** [a]'s recording profile: its defaults with the stored choices. */
    fun trackProfile(a: Activity = trackActivity): ActivityProfile = RecordingProfiles.profile(a, trackProfiles[a])

    // ---- T161: the live readout's options per activity and entry, and the barometer switch (readout/ReadoutSettings); synced ----

    /**
     * T250: the barometer's mode (Automatic by default; [io.github.jasondorjeshort.dystopo.readout.BarometerMode]): the
     * readout's elevation and climb use the phone's barometer on foot, bike and boat while it agrees with the GNSS,
     * always, or never.
     */
    val barometerMode: io.github.jasondorjeshort.dystopo.readout.BarometerMode get() = READOUT_BAROMETER.value

    /** The barometer is read at all (any mode but Never): T178's trend and its arrow follow this, as they followed T161's switch. */
    val readoutBarometer: Boolean get() = READOUT_BAROMETER.value != io.github.jasondorjeshort.dystopo.readout.BarometerMode.NEVER

    /**
     * T250 (ADR 0033): a store from before T250 holds T161's switch as a boolean under `readoutBarometer`; on reads as
     * Automatic and off as Never, written under the mode's own key and the old one removed. A store that already has the
     * mode keeps it.
     */
    internal fun migrateBarometer(p: SharedPreferences) {
        val old = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.BAROMETER
        if (p.contains(READOUT_BAROMETER.storeKey) || !p.contains(old)) return
        val on = runCatching { p.getBoolean(old, true) }.getOrDefault(true)
        val mode = if (on) io.github.jasondorjeshort.dystopo.readout.BarometerMode.AUTO else io.github.jasondorjeshort.dystopo.readout.BarometerMode.NEVER
        READOUT_BAROMETER.value = mode
        val e = p.edit()
        READOUT_BAROMETER.write(e, mode)
        e.remove(old).apply()
    }

    /**
     * T431 (ADR 0078, ADR 0033): before T431 the sky views had their own show key for flights, `horizonFlights`, beside the
     * map's `mapFlights`. The one key is on when either was on (an unset key read as its default, on); the old key is removed.
     */
    internal fun migrateFlights(p: SharedPreferences) {
        if (!p.contains(KEY_HORIZON_FLIGHTS)) return
        val sky = runCatching { p.getBoolean(KEY_HORIZON_FLIGHTS, true) }.getOrDefault(true)
        val e = p.edit()
        if (sky && !MAP_FLIGHTS.value) {
            MAP_FLIGHTS.value = true
            MAP_FLIGHTS.write(e, true)
        }
        e.remove(KEY_HORIZON_FLIGHTS).apply()
    }

    /** The stored options by [io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.key] (`readout.<activity>.<entry>`); missing ones are the defaults. */
    @Volatile var readoutEntries: Map<String, String> = emptyMap()
        private set

    /** Stores one activity's entry options ([value] already checked by `ReadoutSettings.parseValue`; null: back to the defaults). */
    fun setReadoutEntry(key: String, value: String?) {
        readoutEntries = if (value == null) readoutEntries - key else readoutEntries + (key to value)
        prefs?.edit()?.apply { if (value == null) remove(key) else putString(key, value) }?.apply()
    }

    /** [a]'s readout options (the remembered activity's by default): its defaults with the stored values and the barometer switch. */
    fun readoutOptions(a: Activity = trackActivity): io.github.jasondorjeshort.dystopo.readout.ReadoutOptions =
        io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.options(a, readoutEntries, barometerMode, climbWindowS)

    // ---- T177: the readout bar's switch and the climb window (readout/ReadoutSettings); synced ----

    /** The bar beside the scale bar (default on); off draws the scale bar alone and stops the barometer. */
    val readoutBar: Boolean get() = READOUT_BAR.value

    /** The climb rate's window in seconds: 30, 60 (default), 300 or 600. */
    val climbWindowS: Int get() = CLIMB_WINDOW.value

    // ---- T178: the pressure-fall warning (readout/PressureWatch); synced ----

    const val KEY_PRESSURE_FALL_WARNING = "pressureFallWarning"

    /** The fall in 3 hours that warns: Off, More warnings (3 hPa), Standard (4, default) or Fewer (6); T337: shown in [pressureUnit]. */
    val pressureFallWarning: io.github.jasondorjeshort.dystopo.readout.FallWarning get() = PRESSURE_FALL_WARNING.value

    // ---- T176: the position button's layout, its close zoom and the orientation lock (controls/RecenterButton); synced ----

    /** The position button's layout: 1 (the default, one button), 2 (plus the orientation button), 3 (plus the lock). */
    val mapControls: Int get() = MAP_CONTROLS.value

    /** The zoom a tap on the position button brings the map to (default 14); a tap never zooms out. */
    val recenterZoom: Int get() = RECENTER_ZOOM.value

    /** "Keep north up" (default off): no gesture changes the orientation; only the orientation button and the navigation card do. */
    val orientationLock: Boolean get() = ORIENTATION_LOCK.value

    // ---- T187: water along the route (routing/RouteWater) and its spoken line (nav/NavSession); synced ----

    /** Water along a planned or navigated route on the cards, the map and the navigation card (default on). */
    val waterAlongRoute: Boolean get() = WATER_ALONG_ROUTE.value

    /** While navigating, the last water before a stretch of more than 5 km without any is said once (default off). */
    val waterSpoken: Boolean get() = WATER_SPOKEN.value

    // ---- T182: how far "What can I see from here" looks (viewshed/ViewshedSession); synced ----

    /** The viewshed's range in km: 10, 30 (the default) or 100 (the survey: the apps split, and the phone's cost differs). */
    val viewRangeKm: Int get() = VIEW_RANGE.value

    // ---- T184: the route card's time as a range or one number (routing/PaceSettings); synced ----

    const val KEY_TIME_ESTIMATE_FORM = "timeEstimateForm"
    const val TIME_RANGE = "range"
    const val TIME_ONE = "one"
    val TIME_FORMS = listOf(TIME_RANGE, TIME_ONE)

    /** The route card's time: `range` ("about 4:30" over "4:10 to 4:50", the default) or `one` (the single number). */
    val timeEstimateForm: String get() = TIME_ESTIMATE_FORM.value

    // ---- T194: the spoken line before a long sunny stretch while navigating (nav/NavShade); synced ----

    const val KEY_SHADE_SPOKEN = "shadeSpoken"

    /** `off`, `hot` (on hot days, the default: 25 C at the walker's height, routing/HotDay) or `always`. */
    val shadeSpoken: io.github.jasondorjeshort.dystopo.routing.ShadeSpoken get() = SHADE_SPOKEN.value

    // T282: how a drive is planned ("Plan drives for", ADR 0063 Decision 1): the phone's router and a remote plan read it.
    const val KEY_DRIVE_PREFERENCE = "drivePreference"
    val drivePreference: io.github.jasondorjeshort.dystopo.routing.DrivePreference get() = DRIVE_PREFERENCE.value
    // end T282
    // end T194

    // ---- T203: a position from the terrain while the GPS is poor or gone (tracking/TerrainSource); synced ----

    const val KEY_ESTIMATE_POSITION = "estimatePosition"

    /** "Estimate position when GPS is poor", on by default (ADR 0044: no practice to follow, a cost in battery, a guess that can mislead). */
    val estimatePosition: Boolean get() = ESTIMATE_POSITION.value
    // end T203

    // ---- T213: where the user's tracks leave the mapped trails, on the map (divergence/DivergenceLayer); synced ----

    const val KEY_SHOW_DIVERGENCE = "showDivergence"

    /** "Show trail disagreements", on by default: a layer switch as every overlay has (the survey of 2026-11-02). */
    val showDivergence: Boolean get() = SHOW_DIVERGENCE.value
    // end T213

    // ---- T126: spoken turn directions while navigating (nav/NavSpeech), off by default; synced (sync/SettingsSync) ----

    val navSpeech: Boolean get() = NAV_SPEECH.value

    // ---- T100: the map orientation kept across restarts (controls/MapOrientation): north-up or facing ----

    private const val KEY_MAP_ORIENTATION = "mapOrientation"

    @Volatile var mapOrientation: String = "north-up"
        private set

    fun setMapOrientation(key: String) {
        mapOrientation = key
        prefs?.edit()?.putString(KEY_MAP_ORIENTATION, key)?.apply()
    }

    // ---- T91: navigation thresholds (the T65 constants) ----

    const val DEFAULT_NAV_STALE_S = 30
    const val DEFAULT_NAV_START_M = 2000
    const val DEFAULT_NAV_SNOOZE_MIN = 10
    val NAV_STALE_RANGE = 5..600
    val NAV_START_RANGE = 100..50_000
    val NAV_SNOOZE_RANGE = 1..240

    /** A GPS fix older than this is not used, and with no usable fix for this long the bar says so (seconds). */
    val navStaleS: Int get() = NAV_STALE_S.value
    /** The last known location starts navigation only within this of the line (metres). */
    val navStartM: Int get() = NAV_START_M.value
    /** The banner's Snooze button holds the off-route alert this long (minutes). */
    val navSnoozeMin: Int get() = NAV_SNOOZE_MIN.value

    // ---- T57: routing snap distance, debug server port ----

    const val DEFAULT_ROUTE_SNAP_M = 300
    /** How far a tapped start or end may be from the nearest trail or road, metres. */
    val ROUTE_SNAP_RANGE = 50..1000

    /** T57: the route planner's snap distance (default 300 m, up to 1 km). */
    val routeSnapM: Int get() = ROUTE_SNAP_M.value

    /**
     * T57: debug builds serve the debug routes on a random loopback port announced only in logcat
     * ([DystopoApp.debugPort]); with this set (`POST /settings?debugFixedPort=1`, from the next launch) they
     * stay on the tile server's port 8686 with the `/health` token bootstrap, as before T57.
     */
    val debugFixedPort: Boolean get() = DEBUG_FIXED_PORT.value

    // ---- T41: cache caps ----

    private const val KEY_ONLINE_CACHE_MB = "onlineCacheMb"
    private const val KEY_CONTOUR_CACHE_MB = "contourCacheMb"
    private const val KEY_CACHE_BUDGET_MB = "cacheBudgetMb" // T112

    /** T112: the caps default to the default total ([BudgetPlan.DEFAULT_MB]): each is a ceiling under the one budget. */
    const val DEFAULT_ONLINE_CACHE_MB = 1024L
    const val DEFAULT_CONTOUR_CACHE_MB = 1024L

    /** The caps before T112 (what an install that never set one had), for [BudgetPlan.migrate]. */
    private const val PRE_BUDGET_CAP_MB = 256L

    /** Allowed range of either cap set on its own (`POST /settings`), in MB. */
    val CACHE_MB_RANGE = 16L..8192L

    /** T112: the range a stored cap may have: the cache budget sets both caps to its total, up to 1 TB. */
    val CACHE_CAP_MB_RANGE = CACHE_MB_RANGE.first..io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan.RANGE_MB.last

    /**
     * T115 (T112's follow-up): the range of [pinnedCacheMb], up to the cache budget's 1 TB. It shared [CACHE_MB_RANGE]
     * and stopped at 8 GB, below the Large preset (128 GB), so a phone with room for a long trip's areas could not pin them.
     */
    val PINNED_CACHE_MB_RANGE = CACHE_MB_RANGE.first..io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan.RANGE_MB.last

    /** Cap of the online tile cache (fetched DEM, OSM, glyphs and online contours), MB; T112: a ceiling under [cacheBudgetMb]. */
    @Volatile var onlineCacheMb: Long = DEFAULT_ONLINE_CACHE_MB
        private set

    /** Cap of the contour tile cache over every pack's directory, MB; T112: a ceiling under [cacheBudgetMb]. */
    @Volatile var contourCacheMb: Long = DEFAULT_CONTOUR_CACHE_MB
        private set

    /**
     * T112: the one cache budget over online tiles, contours and shading, and source data (MB;
     * [io.github.jasondorjeshort.dystopo.app.cachebudget.CacheBudget]). An install from before T112 gets the small preset, or
     * its two caps together when they were raised past it ([BudgetPlan.migrate]), stored at first load.
     */
    @Volatile var cacheBudgetMb: Long = io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan.DEFAULT_MB
        private set

    private fun loadCaches(p: SharedPreferences) {
        onlineCacheMb = p.getLong(KEY_ONLINE_CACHE_MB, DEFAULT_ONLINE_CACHE_MB).coerceIn(CACHE_CAP_MB_RANGE)
        contourCacheMb = p.getLong(KEY_CONTOUR_CACHE_MB, DEFAULT_CONTOUR_CACHE_MB).coerceIn(CACHE_CAP_MB_RANGE)
        pinnedCacheMb = p.getLong(KEY_PINNED_CACHE_MB, DEFAULT_PINNED_CACHE_MB).coerceIn(PINNED_CACHE_MB_RANGE) // T115
        val plan = io.github.jasondorjeshort.dystopo.app.cachebudget.BudgetPlan
        cacheBudgetMb = if (p.contains(KEY_CACHE_BUDGET_MB)) {
            p.getLong(KEY_CACHE_BUDGET_MB, plan.DEFAULT_MB).coerceIn(plan.RANGE_MB)
        } else {
            plan.migrate(p.getLong(KEY_ONLINE_CACHE_MB, PRE_BUDGET_CAP_MB), p.getLong(KEY_CONTOUR_CACHE_MB, PRE_BUDGET_CAP_MB))
                .also { p.edit().putLong(KEY_CACHE_BUDGET_MB, it).apply() }
        }
    }

    /** T112: sets and persists the total (the caller checked [BudgetPlan.RANGE_MB] and runs the budget). */
    fun setCacheBudgetMb(mb: Long) {
        cacheBudgetMb = mb
        prefs?.edit()?.putLong(KEY_CACHE_BUDGET_MB, mb)?.apply()
    }

    /** T112: both caps to the total [mb] (the budget's ceilings; the caller resizes the caches). */
    fun setCapsFromBudget(mb: Long) {
        onlineCacheMb = mb
        contourCacheMb = mb
        prefs?.edit()?.putLong(KEY_ONLINE_CACHE_MB, mb)?.putLong(KEY_CONTOUR_CACHE_MB, mb)?.apply()
    }

    private const val KEY_PINNED_CACHE_MB = "pinnedCacheMb"
    const val DEFAULT_PINNED_CACHE_MB = 2048L

    /** T91: budget of the pinned tiles of offline areas (no longer counted in [onlineCacheMb]); a download that would pass it is refused, MB ([PINNED_CACHE_MB_RANGE]). */
    @Volatile var pinnedCacheMb: Long = DEFAULT_PINNED_CACHE_MB
        private set

    fun setPinnedCacheMb(mb: Long) {
        pinnedCacheMb = mb
        prefs?.edit()?.putLong(KEY_PINNED_CACHE_MB, mb)?.apply()
    }

    // T130: the corridor every trip keeps offline, metres each side (0: off); validated and applied by areas/TripCorridors.
    val tripCorridorM: Int get() = TRIP_CORRIDOR_M.value
    fun setTripCorridorM(m: Int) = set(TRIP_CORRIDOR_M, m)

    /** Sets and persists a cap (the caller checked the range and resizes the cache). */
    fun setOnlineCacheMb(mb: Long) {
        onlineCacheMb = mb
        prefs?.edit()?.putLong(KEY_ONLINE_CACHE_MB, mb)?.apply()
    }

    fun setContourCacheMb(mb: Long) {
        contourCacheMb = mb
        prefs?.edit()?.putLong(KEY_CONTOUR_CACHE_MB, mb)?.apply()
    }

    /**
     * T38: the Dystopo server for online mode (tiles where no pack covers the view, "Download this
     * region"), e.g. `http://10.0.2.2:8765`; empty for offline only. Empty by default, except in a debug
     * build on the emulator ([EMULATOR_DEBUG_SERVER]).
     */
    @Volatile var server: String = ""
        private set

    private fun defaultServer(): String {
        val emulator = Build.FINGERPRINT.startsWith("generic") || Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") || Build.PRODUCT.contains("sdk")
        return if (BuildConfig.DEBUG && emulator) EMULATOR_DEBUG_SERVER else ""
    }

    /** Normalizes a server setting: "" (offline only) or `http(s)://host[:port][/path]` without a trailing slash; null if invalid. */
    fun normalizeServer(value: String): String? {
        val v = value.trim().trimEnd('/')
        if (v.isEmpty()) return ""
        val ok = Regex("""^https?://[A-Za-z0-9.\-\[\]:]+(/[A-Za-z0-9._~\-/]*)?$""").matches(v)
        return v.takeIf { ok }
    }

    /** Sets and persists the server (already normalized by [normalizeServer]). */
    fun setServer(value: String) {
        server = value
        prefs?.edit()?.putString(KEY_SERVER, value)?.apply()
    }

    /** Sets and persists the text scale; the caller has checked the range (see [SettingsRoutes]). */
    fun setTextScale(value: Double): Double {
        val v = MapLibreStyle.clampTextScale(value)
        textScale = v
        prefs?.edit()?.putFloat(KEY_TEXT_SCALE, v.toFloat())?.apply()
        return v
    }

    /** The user's choice of units (null clears it, so the next pack or fix seeds it again). */
    fun setUnits(units: ContourUnits?) {
        store(if (units == null) UnitPreference() else UnitPreference(units, "user"))
    }

    /**
     * Seeds the units from the home area once: a no-op when they are already set. Returns true when this
     * call set them and the effective units changed (the caller then rebuilds the style and contour tiles).
     */
    @Synchronized
    fun seedUnits(lat: Double, lon: Double, source: String): Boolean {
        val before = units
        val next = unitPreference.seeded(lat, lon, source)
        if (next == unitPreference) return false
        store(next)
        return units != before
    }

    private fun store(p: UnitPreference) {
        unitPreference = p
        prefs?.edit()?.apply {
            val u = p.units
            if (u == null) remove(KEY_UNITS) else putString(KEY_UNITS, u.symbol)
            if (p.source == null) remove(KEY_UNITS_SOURCE) else putString(KEY_UNITS_SOURCE, p.source)
        }?.apply()
    }

    /** Stored map options; a value that no longer parses (say an interval of the other unit system) falls back to its default. */
    private fun loadMapOptions(p: SharedPreferences): MapOptions {
        var o = MapOptions()
        for (key in MapOptions.KEYS) {
            val raw = p.getString(MAP_PREFIX + key, null) ?: continue
            o = runCatching { MapOptions.parse(mapOf(key to raw), o, units) }.getOrDefault(o)
        }
        return o
    }

    /** Sets and persists the map options (validated by the caller, see [SettingsRoutes]). */
    fun setMapOptions(o: MapOptions) {
        mapOptions = o
        prefs?.edit()?.apply {
            val json = o.json(units)
            for (key in MapOptions.KEYS) putString(MAP_PREFIX + key, json[key].toString())
        }?.apply()
    }

    fun setWarmup(on: Boolean) {
        warmup = on
        prefs?.edit()?.putBoolean(KEY_WARMUP, on)?.apply()
    }

    fun json(): Map<String, Any?> = mapOf(
        "textScale" to textScale,
        "textScaleRange" to listOf(MapLibreStyle.MIN_TEXT_SCALE, MapLibreStyle.MAX_TEXT_SCALE),
        "baseTextScale" to MapLibreStyle.BASE_TEXT_SCALE,
        "server" to server,
        "units" to units.symbol,
        "unitsSet" to (unitPreference.units != null),
        "unitsSource" to (unitPreference.source ?: "locale default (not set yet)"),
        "warmup" to warmup,
        "onlineCacheMb" to onlineCacheMb, // T41
        "pinnedCacheMb" to pinnedCacheMb, // T91
        "contourCacheMb" to contourCacheMb,
        "cacheBudgetMb" to cacheBudgetMb, // T112
        "routeSnapRange" to listOf(ROUTE_SNAP_RANGE.first, ROUTE_SNAP_RANGE.last), // T57
        "turnDeadline" to turnDeadline, // T163
        // T172: the remembered activity's profile's four choices, and every activity's (stored value or null for the defaults)
        "trackProfile" to RecordingProfiles.json(trackProfile()),
        "trackProfiles" to Activity.entries.associate { a -> a.code to (RecordingProfiles.json(trackProfile(a)) + mapOf("stored" to trackProfiles[a])) },
        // T161: the remembered activity's readout options per entry, and the stored values
        "readout" to readoutOptions().let { o -> io.github.jasondorjeshort.dystopo.readout.ReadoutEntry.entries.associate { e -> e.code to o[e].encode() } },
        "readoutStored" to readoutEntries,
    ) + PLAIN.associate { it.key to it.jsonValue() } + mapOptions.json(units) // T248: every plain setting; T47

    // ---- T248: the registry of plain settings ----
    //
    // One line per setting whose value is one stored key: its key (the `POST /settings` key, the stored key and, when
    // synced, `app.<key>` in the sync log), its default and its kind. The line alone puts it in `GET /settings`, in
    // `POST /settings` (parsed, refused with a 400 naming the key, stored, published), in [load] and in the sync replica
    // (`SettingsSync.current()`, `publish()` and `pull()`); the app reads `X.value`. What still takes code: a row in
    // `settings/SettingsLayout.kt` and `SettingsPages.kt` (`change(SettingsRoutes.Parsed.Ok.of(X, v))`), a help text,
    // and a line in `SettingsRoutes.apply` only when a change must act at once. Composites keep their own code and are
    // listed by key in `SettingsRoutes.COMPOSITE_KEYS`. A key's stored type never changes (ADR 0033); renaming one is a
    // migration. Declared last: the lines read the ranges above.

    private val registry = ArrayList<Setting<*>>()

    /** Every plain setting, in the order of the lines below. */
    val PLAIN: List<Setting<*>> get() = registry

    /** Sets and stores a plain setting (the caller parsed it; `SettingsRoutes.apply` acts on the change). */
    fun <T : Any> set(s: Setting<T>, v: T) {
        s.value = v
        prefs?.edit()?.also { s.write(it, v) }?.let { if (s.commitNow) it.commit() else it.apply() }
    }

    private fun <T : Any> add(s: Setting<T>): Setting<T> {
        require(registry.none { it.key == s.key }) { "two plain settings named ${s.key}" }
        registry += s
        return s
    }

    /** A switch: `1`/`0` (also `true`, `on`, `yes`) to `POST /settings`, stored as a boolean, synced `on`/`off`. */
    private fun flag(key: String, default: Boolean, synced: Boolean = false, commitNow: Boolean = false) =
        add(Setting(key, default, synced, Setting.Type.FLAG, { Setting.parseFlag(it) }, { "$key must be 1 or 0 (got $it)" }, commitNow = commitNow))

    /** A whole number in [range] (a decimal is rounded), stored as an int and synced as its digits; a stored value outside is brought into it. */
    private fun whole(key: String, default: Int, range: IntRange, unit: String, synced: Boolean = false) =
        add(Setting(key, default, synced, Setting.Type.INT, { Setting.parseWhole(it, range) }, { "$key must be between ${range.first} and ${range.last} $unit (got $it)" }, { it.coerceIn(range) }))

    val ROUTE_SNAP_M = whole("routeSnapM", DEFAULT_ROUTE_SNAP_M, ROUTE_SNAP_RANGE, "m") // T57: the next plan uses it
    val DEBUG_FIXED_PORT = flag("debugFixedPort", false, commitNow = true) // T57: from the next launch (committed: a restart follows)
    val NAV_STALE_S = whole("navStaleS", DEFAULT_NAV_STALE_S, NAV_STALE_RANGE, "s") // T91: from the next navigation start
    val NAV_START_M = whole("navStartM", DEFAULT_NAV_START_M, NAV_START_RANGE, "m")
    val NAV_SNOOZE_MIN = whole("navSnoozeMin", DEFAULT_NAV_SNOOZE_MIN, NAV_SNOOZE_RANGE, "min")
    val NAV_SPEECH = flag("navSpeech", false, synced = true) // T126
    val TRIP_CORRIDOR_M = add(Setting("tripCorridorM", io.github.jasondorjeshort.dystopo.areas.TripCorridor.DEFAULT_WIDTH_M, true, Setting.Type.INT, // T130, T136: whole metres, 0 off
        { io.github.jasondorjeshort.dystopo.app.areas.parseCorridorWidth(it) }, { io.github.jasondorjeshort.dystopo.app.areas.corridorWidthError(it) },
        { it.takeIf { m -> io.github.jasondorjeshort.dystopo.areas.TripCorridor.validWidth(m) } }))
    val PACE_STANDARD = flag("paceStandard", false, synced = true) // T164
    val PACE_FIT = add(Setting("paceFit", "", true, Setting.Type.STRING, // T164: PaceFits.encode's value, "" for none
        { r -> r.toString().trim().takeIf { io.github.jasondorjeshort.dystopo.routing.PaceFits.decode(it) != null } }, { "paceFit is not a fit this build reads (got ${it.toString().trim()})" }))
    val PACE_SINCE = add(Setting("paceSince", 0L, true, Setting.Type.LONG, // T164: epoch ms, 0 every track
        { r -> ((r as? Number)?.toLong() ?: r.toString().trim().toLongOrNull())?.takeIf { it >= 0 } }, { "paceSince must be a time in epoch milliseconds, 0 for every track (got $it)" }))
    val TURN_MARGIN_MIN = whole("turnMarginMin", io.github.jasondorjeshort.dystopo.nav.TurnAround.DEFAULT_MARGIN_MIN, io.github.jasondorjeshort.dystopo.nav.TurnAround.MARGIN_RANGE, "min", synced = true) // T163
    val TRACK_ACTIVITY = add(Setting("trackActivity", Activity.FOOT, true, Setting.Type.code({ it.code }, { Activity.of(it) }), // T172: an activity code
        { Activity.of(it.toString().trim().lowercase()) }, { "trackActivity must be one of ${Activity.entries.map { a -> a.code }} (got $it)" }))
    val READOUT_BAROMETER = add(Setting(io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.BAROMETER, io.github.jasondorjeshort.dystopo.readout.BarometerMode.AUTO, true, // T161, T250: the mode
        Setting.Type({ p, k, d -> p.getString(k, null)?.let { io.github.jasondorjeshort.dystopo.readout.BarometerMode.of(it) } ?: d }, { e, k, v -> e.putString(k, v.code) },
            { io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.syncValue(it) }, { it.code }),
        { io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.parseBarometer(it.toString()) },
        { "readoutBarometer must be auto, always or never (1 and 0 read as auto and never) (got $it)" },
        storeKey = io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.BAROMETER_STORED))
    val MAP_CONTROLS = whole("mapControls", 1, io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.LAYOUTS, "buttons", synced = true) // T176
    val RECENTER_ZOOM = whole("recenterZoom", io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.DEFAULT_CLOSE_ZOOM, io.github.jasondorjeshort.dystopo.app.controls.OrientationRules.CLOSE_ZOOM_RANGE, "(zoom level)", synced = true)
    val ORIENTATION_LOCK = flag("orientationLock", false, synced = true)
    val READOUT_BAR = flag(io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.BAR, true, synced = true) // T177
    val CLIMB_WINDOW = add(Setting(io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.CLIMB_WINDOW, io.github.jasondorjeshort.dystopo.readout.ReadoutOptions.DEFAULT_CLIMB_WINDOW_S, true, Setting.Type.INT, // T177: seconds
        { io.github.jasondorjeshort.dystopo.app.readout.ReadoutSettings.parseClimbWindow(it.toString()) }, { "climbWindow must be 30, 60, 300 or 600 seconds (got $it)" },
        { it.takeIf { s -> s in io.github.jasondorjeshort.dystopo.readout.ReadoutOptions.CLIMB_WINDOWS_S } }))
    val PRESSURE_FALL_WARNING = add(Setting(KEY_PRESSURE_FALL_WARNING, io.github.jasondorjeshort.dystopo.readout.FallWarning.DEFAULT, true, // T178
        Setting.Type.code({ it.code }, { io.github.jasondorjeshort.dystopo.readout.FallWarning.parse(it) }),
        { io.github.jasondorjeshort.dystopo.readout.FallWarning.parse(it.toString()) }, { "$KEY_PRESSURE_FALL_WARNING must be off, more, standard or fewer (or 0, 3, 4, 6) (got $it)" }))
    val WATER_ALONG_ROUTE = flag("waterAlongRoute", true, synced = true) // T187
    val WATER_SPOKEN = flag("waterSpoken", false, synced = true)
    val VIEW_RANGE = add(Setting("viewRange", io.github.jasondorjeshort.dystopo.dem.Viewshed.DEFAULT_RANGE_KM, true, Setting.Type.INT, // T182: km
        { raw -> ((raw as? Number)?.toDouble() ?: raw.toString().trim().removeSuffix("km").trim().toDoubleOrNull())?.takeIf { it.isFinite() && it.toInt().toDouble() == it && it.toInt() in io.github.jasondorjeshort.dystopo.dem.Viewshed.RANGES_KM }?.toInt() },
        { "viewRange must be one of ${io.github.jasondorjeshort.dystopo.dem.Viewshed.RANGES_KM.joinToString(", ")} km (got $it)" },
        { it.takeIf { km -> km in io.github.jasondorjeshort.dystopo.dem.Viewshed.RANGES_KM } }))
    val TIME_ESTIMATE_FORM = add(Setting(KEY_TIME_ESTIMATE_FORM, TIME_RANGE, true, Setting.Type.STRING, // T184
        { v -> v.toString().trim().lowercase().takeIf { it in TIME_FORMS } }, { "$KEY_TIME_ESTIMATE_FORM must be range or one (got $it)" }, { it.takeIf { f -> f in TIME_FORMS } }))
    val SHADE_SPOKEN = add(Setting(KEY_SHADE_SPOKEN, io.github.jasondorjeshort.dystopo.routing.ShadeSpoken.DEFAULT, true, // T194
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.routing.ShadeSpoken.parse(it) }),
        { io.github.jasondorjeshort.dystopo.routing.ShadeSpoken.parse(it.toString()) }, { "$KEY_SHADE_SPOKEN must be off, hot or always (got $it)" }))
    val ESTIMATE_POSITION = flag(KEY_ESTIMATE_POSITION, true, synced = true) // T203
    val SHOW_DIVERGENCE = flag(KEY_SHOW_DIVERGENCE, true, synced = true) // T213
    // T278: the route card's Trip details row open or folded (routing/RouteControls.kt, TripDetails); per device, no row.
    val TRIP_DETAILS_OPEN = flag("tripDetailsOpen", false)
    // end T278
    // T263: "Ask which activity when a recording starts": Record opens the picker (on, the owner's choice of 2026-11-11), or
    // starts with the current activity at once (off; tracking/ActivityPicker.kt). Synced.
    val RECORD_ASK_ACTIVITY = flag(KEY_RECORD_ASK_ACTIVITY, true, synced = true)
    // end T263
    // T282: "Plan drives for" (ADR 0063 Decision 1): `time` (Least time, the default), `fuel` (Least fuel, T285) or `quick`
    // (Quicker planning); a stored value this build does not know reads as the default and is not written back. Synced.
    val DRIVE_PREFERENCE = add(Setting(KEY_DRIVE_PREFERENCE, io.github.jasondorjeshort.dystopo.routing.DrivePreference.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.routing.DrivePreference.of(it) }),
        { io.github.jasondorjeshort.dystopo.routing.DrivePreference.of(it.toString()) },
        { "$KEY_DRIVE_PREFERENCE must be one of ${io.github.jasondorjeshort.dystopo.routing.DrivePreference.entries.joinToString(", ") { p -> p.key }} (got $it)" }))
    // end T282
    // T307: "Sky plot" in the GPS view (ADR 0044: the apps split; the survey of 2026-11-19 in the GPS view's idea): `phone`
    // (Follow the phone, the default) or `north` (North up); a stored value this build does not know reads as the default. Synced.
    const val KEY_SKY_PLOT = "skyPlot"
    val SKY_PLOT = add(Setting(KEY_SKY_PLOT, io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.of(it) }),
        { io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation.of(it.toString()) },
        { "$KEY_SKY_PLOT must be phone or north (got $it)" }))
    val skyPlot: io.github.jasondorjeshort.dystopo.gnss.SkyPlotOrientation get() = SKY_PLOT.value
    // end T307
    // T308: the Horizon view's layer toggles (Satellites, Peaks, Sun), all on by default, each synced as the map's own layer
    // choices are (`MapOptions.KEYS`); no settings row: the view's toggle buttons set them (ADR 0033: three keys added).
    const val KEY_HORIZON_SATELLITES = "horizonSatellites"
    const val KEY_HORIZON_PEAKS = "horizonPeaks"
    const val KEY_HORIZON_SUN = "horizonSun"
    val HORIZON_SATELLITES = flag(KEY_HORIZON_SATELLITES, true, synced = true)
    val HORIZON_PEAKS = flag(KEY_HORIZON_PEAKS, true, synced = true)
    val HORIZON_SUN = flag(KEY_HORIZON_SUN, true, synced = true)
    // T419: "Towns and cities" (the sky views' towns and cities in view), on by default, synced as the other toggles; its
    // button stands with them in each sky view (ADR 0068: one show key for the sky views; ADR 0033: one key added).
    const val KEY_HORIZON_TOWNS = "horizonTowns"
    val HORIZON_TOWNS = flag(KEY_HORIZON_TOWNS, true, synced = true)

    /** The setting behind [layer]'s toggle. */
    fun horizonLayer(layer: io.github.jasondorjeshort.dystopo.horizon.HorizonLayer): Setting<Boolean> = when (layer) {
        io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.SATELLITES -> HORIZON_SATELLITES
        io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.PEAKS -> HORIZON_PEAKS
        io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.SUN -> HORIZON_SUN
        io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.FLIGHTS -> MAP_FLIGHTS // T312; T431: the one show key for flights (ADR 0078)
        io.github.jasondorjeshort.dystopo.horizon.HorizonLayer.TOWNS -> HORIZON_TOWNS // T419
    }
    val horizonLayers: io.github.jasondorjeshort.dystopo.horizon.HorizonLayers
        get() = io.github.jasondorjeshort.dystopo.horizon.HorizonLayers(HORIZON_SATELLITES.value, HORIZON_PEAKS.value, HORIZON_SUN.value, MAP_FLIGHTS.value, HORIZON_TOWNS.value)
    // end T308
    // T311: Flight tracking (the Flights layer, off by default: a new data flow), its refresh interval (20 s; 10, 20, 30 or
    // 60) and how airports read (codes on labels and both on the card; codes; cities). Each synced, ADR 0044 (the research
    // finding of 2026-11-20 and the owner's answer in its idea); ADR 0033: three keys added. Rows: Settings › Map options.
    const val KEY_AIRCRAFT = "aircraft"
    const val KEY_AIRCRAFT_REFRESH = "aircraftRefreshS"
    const val KEY_AIRCRAFT_AIRPORTS = "aircraftAirports"
    val AIRCRAFT = flag(KEY_AIRCRAFT, false, synced = true)
    val AIRCRAFT_REFRESH_S = add(Setting(KEY_AIRCRAFT_REFRESH, io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.REFRESH_DEFAULT_S, true, Setting.Type.INT,
        { raw -> ((raw as? Number)?.toDouble() ?: raw.toString().trim().removeSuffix("s").trim().toDoubleOrNull())?.takeIf { it.isFinite() && it.toInt().toDouble() == it && it.toInt() in io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.REFRESH_CHOICES_S }?.toInt() },
        { "$KEY_AIRCRAFT_REFRESH must be one of ${io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.REFRESH_CHOICES_S.joinToString(", ")} seconds (got $it)" },
        { it.takeIf { s -> s in io.github.jasondorjeshort.dystopo.aircraft.AircraftRules.REFRESH_CHOICES_S } }))
    val AIRCRAFT_AIRPORTS = add(Setting(KEY_AIRCRAFT_AIRPORTS, io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.of(it) }),
        { io.github.jasondorjeshort.dystopo.aircraft.AirportNaming.of(it.toString()) },
        { "$KEY_AIRCRAFT_AIRPORTS must be both, codes or cities (got $it)" }))
    // end T311
    // T312: the Horizon view's Flights toggle (on by default; its button shows only while Flight tracking is on) was a key of
    // its own, `horizonFlights`, until T431 made it [MAP_FLIGHTS] (ADR 0078: one show key for flights in every view; the
    // stored value is folded in by [migrateFlights]); and "Sky range" (ADR 0044: the apps split, the finding of 2026-11-20):
    // which aircraft the layer draws, `overhead` (above 45°), `near` (within 50 km) or `all` (the default); a stored value
    // this build does not know reads as the default. Synced (ADR 0033).
    /** T431: the sky views' old show key for flights, read once by [migrateFlights] and removed. */
    const val KEY_HORIZON_FLIGHTS = "horizonFlights"
    const val KEY_SKY_RANGE = "skyRange"
    val SKY_RANGE = add(Setting(KEY_SKY_RANGE, io.github.jasondorjeshort.dystopo.horizon.SkyRange.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.horizon.SkyRange.of(it) }),
        { io.github.jasondorjeshort.dystopo.horizon.SkyRange.of(it.toString()) },
        { "$KEY_SKY_RANGE must be overhead, near or all (got $it)" }))
    val skyRange: io.github.jasondorjeshort.dystopo.horizon.SkyRange get() = SKY_RANGE.value
    // end T312
    // T314: which flights show route lines on the map, `selected` (the default: the tapped flight only, as before) or `all`
    // (also a faint line origin > aircraft > destination on every other flight whose route fits). A setting by ADR 0044:
    // the owner asked for an option to compare the two. Synced (ADR 0033: one key added). Row: Settings › Map options.
    const val KEY_AIRCRAFT_ROUTE_LINES = "aircraftRouteLines"
    val AIRCRAFT_ROUTE_LINES = add(Setting(KEY_AIRCRAFT_ROUTE_LINES, io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.of(it) }),
        { io.github.jasondorjeshort.dystopo.aircraft.RouteLinesMode.of(it.toString()) },
        { "$KEY_AIRCRAFT_ROUTE_LINES must be selected or all (got $it)" }))
    // end T314
    // T330: how the Panorama view is steered (wave 46's choice (g); ADR 0064 and ADR 0044: the apps split), `drag` (the
    // default) or `follow` (the phone's attitude); a stored value this build does not know reads as the default. Synced
    // (ADR 0033: one key added). Row: Settings › Navigation and tracking, under Sky range; the plot's "Follow phone" flips it.
    const val KEY_PANORAMA_STEERING = "panoramaSteering"
    val PANORAMA_STEERING = add(Setting(KEY_PANORAMA_STEERING, io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.of(it) }),
        { io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering.of(it.toString()) },
        { "$KEY_PANORAMA_STEERING must be drag or follow (got $it)" }))
    val panoramaSteering: io.github.jasondorjeshort.dystopo.app.panorama.PanoramaSteering get() = PANORAMA_STEERING.value
    // end T330
    // T337: the unit air pressure reads in (the owner, 2026-11-14 and 2026-11-22): `mbar` (the default for every install,
    // on feet or metres, Units set or not), `hpa`, `inhg` or `mmhg`; its own setting, beside `units` and apart from it
    // (ADR 0022's regional seeding does not reach it). Before T337 the pressure read inHg on feet and hPa on metres, so an
    // install on feet reads mbar after the update (ADR 0033: one key added, synced). A stored value this build does not
    // know reads as the default. Row: Settings › Units and display, under Units. Stored and exported numbers stay hPa.
    const val KEY_PRESSURE_UNIT = "pressureUnit"
    val PRESSURE_UNIT = add(Setting(KEY_PRESSURE_UNIT, io.github.jasondorjeshort.dystopo.render.PressureUnit.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.render.PressureUnit.of(it) }),
        { io.github.jasondorjeshort.dystopo.render.PressureUnit.of(it.toString()) },
        { "$KEY_PRESSURE_UNIT must be mbar, hpa, inhg or mmhg (got $it)" }))
    val pressureUnit: io.github.jasondorjeshort.dystopo.render.PressureUnit get() = PRESSURE_UNIT.value
    // end T337
    // T364: "Show flights", the show key for the Flights layer (the owner, 2026-11-23: Map options "can stay where it is for
    // now and get 'Show flights'"; a setting by the owner's asking, ADR 0044). On by default. Off, no view asks for flights
    // or draws them (`aircraft/AircraftLayer`, `shared/.../aircraft/FlightAsks`). T431 (ADR 0078): the one show key of every
    // view, the map, Horizon, Panorama and List (`horizonFlights` folded in by [migrateFlights]); flipped by its row in
    // Settings › Map options, the map's Flights toggle and the sky views' Flights button. The key keeps its name: renaming it
    // would be a second migration and a sync alias for no gain (ADR 0033). Synced.
    const val KEY_MAP_FLIGHTS = "mapFlights"
    val MAP_FLIGHTS = flag(KEY_MAP_FLIGHTS, true, synced = true)
    // end T364
    // T388: "Coordinate format", how every position the app prints for the user reads (the glance view, the long-press
    // card, the route's origin line, the track controls): `dd` decimal degrees (the default for every install, never
    // seeded by region), `dm` degrees and minutes, `dms` degrees minutes seconds or `utm`; WGS 84 throughout, no datum
    // choice ([io.github.jasondorjeshort.dystopo.geo.CoordinateFormat]). A setting by ADR 0044: the surveyed apps all offer
    // the four as one app-wide choice and users split by habit and by the tools they pair the app with (survey of
    // 2026-11-26). Synced (ADR 0033: one key added); a stored value this build does not know reads as the default, and a
    // synced one is skipped (the phone keeps its own). Row: Settings › Units and display, after Text size (no existing
    // order moves). Debug routes' JSON stays numeric.
    const val KEY_COORDINATE_FORMAT = "coordinateFormat"
    val COORDINATE_FORMAT = add(Setting(KEY_COORDINATE_FORMAT, io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.of(it) }),
        { io.github.jasondorjeshort.dystopo.geo.CoordinateFormat.of(it.toString()) },
        { "$KEY_COORDINATE_FORMAT must be dd, dm, dms or utm (got $it)" }))
    val coordinateFormat: io.github.jasondorjeshort.dystopo.geo.CoordinateFormat get() = COORDINATE_FORMAT.value

    /** T388: [lat], [lon] as text in the user's [coordinateFormat] (every place that prints a position reads it here). */
    fun position(lat: Double, lon: Double): String = coordinateFormat.format(lat, lon)
    // end T388
    // T471: "Volume keys zoom the map" (the owner, 2026-12-07; glove mode): with it on and the map in front, volume up zooms
    // in one level and volume down one out (`map/VolumeKeyZoom.kt`). Off by default: an opt-in that takes over system keys
    // (the coordinator's call under ADR 0031, the owner's to adjust). Synced (ADR 0033: one key added). Row: Settings › Map
    // options, last. Android only: the web side has no such keys.
    const val KEY_VOLUME_KEYS_ZOOM = "volumeKeysZoom"
    val VOLUME_KEYS_ZOOM = flag(KEY_VOLUME_KEYS_ZOOM, false, synced = true)
    // end T471
    // T443d (ADR 0060's refresh settings; the owner, 2026-11-11): "Keep offline maps up to date", `auto` (Automatically, the
    // owner's default) or `tap` (Only when I tap Update), and "Background updates up to", the day's limit of automatic work in MB
    // (250, 500, 1024 the default, 2048, 5120, or 0 for Unlimited; `unlimited` reads as 0). Synced (ADR 0033: two keys added); a
    // stored value this build does not know reads as the default. Rows: the Storage screen (`storage/StorageScreen.kt`); the
    // opening's refresh reads them (`areas/ResumeCheck.kt`, AutoRefresh), the day's counter is `areas/RefreshCount.kt`.
    const val KEY_KEEP_MAPS_UP_TO_DATE = "keepMapsUpToDate"
    const val KEY_BACKGROUND_UPDATES_MB = "backgroundUpdatesMb"
    const val UPDATE_AUTO = "auto"
    const val UPDATE_TAP = "tap"
    val UPDATE_MODES = listOf(UPDATE_AUTO, UPDATE_TAP)
    /** The "Background updates up to" choices in MB, in the chips' order; 0 is Unlimited. */
    val BACKGROUND_UPDATE_CHOICES_MB = listOf(250, 500, 1024, 2048, 5120, 0)
    const val DEFAULT_BACKGROUND_UPDATES_MB = 1024
    val KEEP_MAPS_UP_TO_DATE = add(Setting(KEY_KEEP_MAPS_UP_TO_DATE, UPDATE_AUTO, true, Setting.Type.STRING,
        { v -> v.toString().trim().lowercase().takeIf { it in UPDATE_MODES } }, { "$KEY_KEEP_MAPS_UP_TO_DATE must be auto or tap (got $it)" }, { it.takeIf { m -> m in UPDATE_MODES } }))
    val BACKGROUND_UPDATES_MB = add(Setting(KEY_BACKGROUND_UPDATES_MB, DEFAULT_BACKGROUND_UPDATES_MB, true, Setting.Type.INT,
        { raw -> if (raw.toString().trim().lowercase() == "unlimited") 0 else ((raw as? Number)?.toDouble() ?: raw.toString().trim().toDoubleOrNull())?.takeIf { it.isFinite() && it.toInt().toDouble() == it && it.toInt() in BACKGROUND_UPDATE_CHOICES_MB }?.toInt() },
        { "$KEY_BACKGROUND_UPDATES_MB must be one of ${BACKGROUND_UPDATE_CHOICES_MB.joinToString(", ")} MB, 0 or unlimited for no limit (got $it)" },
        { it.takeIf { mb -> mb in BACKGROUND_UPDATE_CHOICES_MB } }))
    /** "Keep offline maps up to date: Automatically". */
    val updateAutomatically: Boolean get() = KEEP_MAPS_UP_TO_DATE.value == UPDATE_AUTO
    // end T443d
    // T497: the Panorama's camera backdrop on or off (ADR 0083 item 6): per device, off by default, remembered, not synced;
    // no Settings row (the Camera switch under Follow phone sets it, `app/camera/CameraBackdrop.kt`). ADR 0033: one key added.
    val PANORAMA_CAMERA = flag("panoramaCamera", false)
    // end T497
    // T515: "Peak names", how many peak names the sky views lay out (T514's level, `horizon/SkyNames.kt`): `fewer`, `normal`
    // (the default: the finding's measured density, ADR 0044) or `more`; one key for the Panorama and the Horizon view
    // (ADR 0068). Off stays the Peaks toggle, not a fourth level. Synced (ADR 0033: one key added); a stored value this build
    // does not know reads as the default. Row: Settings › Navigation and tracking, under Panorama steering; also the views'
    // own control (`horizon/HorizonScreen.kt` `NamesLevelToggle`). A change lays the names out again once in each view.
    const val KEY_SKY_PEAK_NAMES = "skyPeakNames"
    val SKY_PEAK_NAMES = add(Setting(KEY_SKY_PEAK_NAMES, io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.horizon.NameLevel.of(it) }),
        { io.github.jasondorjeshort.dystopo.horizon.NameLevel.of(it.toString().trim().lowercase()) },
        { "$KEY_SKY_PEAK_NAMES must be fewer, normal or more (got $it)" }))
    val skyPeakNames: io.github.jasondorjeshort.dystopo.horizon.NameLevel get() = SKY_PEAK_NAMES.value
    // end T515
    // T526: "Busy roads", how walking and bike routes weigh busy roads (`routing/Router.kt` `BusyRoads`): `avoid`, `balanced`
    // (the default: T525's weights) or `prefer`; Avoid doubles each road class's excess weight over 1.0, Prefer halves it.
    // Synced (ADR 0033: one key added); a stored value this build does not know reads as the default. Row: Settings ›
    // Navigation and tracking, the page's last. Read per plan by `RoutePlanner` (the packs' router and the server's `busy=`),
    // so the next route, reroute or replan follows a change; a route already on the card keeps its plan.
    const val KEY_BUSY_ROADS = "busyRoads"
    val BUSY_ROADS = add(Setting(KEY_BUSY_ROADS, io.github.jasondorjeshort.dystopo.routing.BusyRoads.DEFAULT, true,
        Setting.Type.code({ it.key }, { io.github.jasondorjeshort.dystopo.routing.BusyRoads.of(it) }),
        { io.github.jasondorjeshort.dystopo.routing.BusyRoads.of(it.toString()) },
        { "$KEY_BUSY_ROADS must be avoid, balanced or prefer (got $it)" }))
    val busyRoads: io.github.jasondorjeshort.dystopo.routing.BusyRoads get() = BUSY_ROADS.value
    // end T526
    // T548 (ADR 0087 item 7; ADR 0080 item 5's `skyRoads` pattern): "Water", lakes, rivers and the sea drawn in both sky
    // views (T546's layer), on by default, synced (ADR 0033: one key added; ADR 0068: one key for the sky views). Its button
    // stands with the layer toggles in the Horizon pane, the Panorama's Layers panel and the List; its row is Settings ›
    // Navigation and tracking, the page's last. The value drives [io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on]
    // ([applySkyWater]: at load, and on every apply that sets it, then both views draw again).
    const val KEY_SKY_WATER = "skyWater"
    val SKY_WATER = flag(KEY_SKY_WATER, true, synced = true)
    val skyWater: Boolean get() = SKY_WATER.value

    /** T548: [SKY_WATER] into the views' switch; [redraw] asks both views to draw again (not at load: nothing is drawn yet). */
    fun applySkyWater(redraw: Boolean) {
        io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on = SKY_WATER.value
        if (redraw) io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.changed()
    }
    // end T548
    // T530 (ADR 0085's amendment section 7, the owner 2026-12-18: "both a distance and a time setting"): "Flight tracking:
    // Distance", how far the view moves from the place last answered before flights are asked for again early: 25, 50 (the
    // default, designed: the wave 60 paragraph's [C8]), 100 or 200 km, or 0 (Off: the refresh alone). Synced (ADR 0033: one
    // key added); a stored value this build does not offer reads as the default. Row: Settings › Data and storage, after
    // Flight tracking: Route lines. Read every tick by `AircraftPoller` through `AircraftRequestRule`.
    const val KEY_AIRCRAFT_DISTANCE = "aircraftDistanceKm"
    val AIRCRAFT_DISTANCE_KM = add(Setting(KEY_AIRCRAFT_DISTANCE, io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.DISTANCE_DEFAULT_KM, true, Setting.Type.INT,
        { raw -> if (raw.toString().trim().lowercase() == "off") 0 else ((raw as? Number)?.toDouble() ?: raw.toString().trim().lowercase().removeSuffix("km").trim().toDoubleOrNull())?.takeIf { it.isFinite() && it.toInt().toDouble() == it && it.toInt() in io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.DISTANCE_CHOICES_KM }?.toInt() },
        { "$KEY_AIRCRAFT_DISTANCE must be one of ${io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.DISTANCE_CHOICES_KM.joinToString(", ")} km, 0 or off for Off (got $it)" },
        { it.takeIf { s -> s in io.github.jasondorjeshort.dystopo.aircraft.AircraftRequestRule.DISTANCE_CHOICES_KM } }))
    // end T530
}

/**
 * T248: one plain phone setting in [AppSettings.PLAIN] (see the registry's comment there): its [key], [default], whether
 * it is [synced] as `app.<key>`, its stored [type], how `POST /settings` reads it ([parse], refused with [error]) and the
 * check a stored value passes (else the default). [value] is what the app uses; [AppSettings.set] changes and stores it.
 */
class Setting<T : Any> internal constructor(
    val key: String,
    val default: T,
    val synced: Boolean,
    internal val type: Type<T>,
    private val parser: (Any) -> T?,
    private val refusal: (Any) -> String,
    private val check: (T) -> T? = { it },
    internal val commitNow: Boolean = false,
    /** T250: the preferences key it is stored under, when not [key] (a key whose stored type changed is a new stored key, ADR 0033). */
    internal val storeKey: String = key,
) {
    @Volatile var value: T = default
        internal set

    /** `POST /settings`' reading of [raw] (a query string or a JSON value): the value, or null for one refused with [error]. */
    fun parse(raw: Any): T? = parser(raw)

    /** The 400's sentence for [raw]; it names the key. */
    fun error(raw: Any): String = refusal(raw)

    /** The value in the sync log (`on`/`off` for a switch, a code for a choice). */
    fun syncValue(v: T = value): String = type.sync(v)

    /** The value in `GET /settings` (a boolean, a number, a string or a choice's code). */
    fun jsonValue(v: T = value): Any = type.json(v)

    internal fun load(p: SharedPreferences) { value = check(type.read(p, storeKey, default)) ?: default }

    internal fun write(e: SharedPreferences.Editor, v: T) = type.write(e, storeKey, v)

    override fun toString() = key

    /** How a value is stored (its preferences type, which never changes for a key), synced and reported. */
    class Type<T : Any>(
        internal val read: (SharedPreferences, String, T) -> T,
        internal val write: (SharedPreferences.Editor, String, T) -> Unit,
        internal val sync: (T) -> String = { it.toString() },
        internal val json: (T) -> Any = { it },
    ) {
        companion object {
            val FLAG = Type<Boolean>({ p, k, d -> p.getBoolean(k, d) }, { e, k, v -> e.putBoolean(k, v) }, { if (it) "on" else "off" })
            val INT = Type<Int>({ p, k, d -> p.getInt(k, d) }, { e, k, v -> e.putInt(k, v) })
            val LONG = Type<Long>({ p, k, d -> p.getLong(k, d) }, { e, k, v -> e.putLong(k, v) })
            val STRING = Type<String>({ p, k, d -> p.getString(k, d) ?: d }, { e, k, v -> e.putString(k, v) })

            /** A choice stored, synced and reported as its code; a stored code this build does not read is the default. */
            fun <T : Any> code(code: (T) -> String, of: (String) -> T?) =
                Type<T>({ p, k, d -> p.getString(k, null)?.let(of) ?: d }, { e, k, v -> e.putString(k, code(v)) }, code, code)
        }
    }

    companion object {
        /** `1`, `true`, `on`, `yes` or `0`, `false`, `off`, `no` (any case); null for anything else. */
        fun parseFlag(raw: Any): Boolean? = when (raw.toString().trim().lowercase()) {
            "1", "true", "on", "yes" -> true
            "0", "false", "off", "no" -> false
            else -> null
        }

        /** A number within [range], rounded to a whole one; null outside it or not a number. */
        fun parseWhole(raw: Any, range: IntRange): Int? {
            val v = (raw as? Number)?.toDouble() ?: raw.toString().trim().toDoubleOrNull()
            if (v == null || !v.isFinite() || v < range.first || v > range.last) return null
            return Math.round(v).toInt()
        }
    }
}
