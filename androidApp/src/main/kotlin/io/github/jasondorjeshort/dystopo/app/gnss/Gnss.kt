package io.github.jasondorjeshort.dystopo.app.gnss

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.tracking.GpsLocationSource
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.gnss.Constellation
import io.github.jasondorjeshort.dystopo.gnss.GnssCases
import io.github.jasondorjeshort.dystopo.gnss.GnssHealth
import io.github.jasondorjeshort.dystopo.gnss.Satellite
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.SweepPacing
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * T307: the phone's GNSS for the GPS view and "Check my GPS". Nothing here runs until something [hold]s it: the view
 * while it is open ([GnssUi]) and the check while it runs ([GnssCheck]). While held it registers a [GnssStatus.Callback]
 * (the satellites: system, number, C/N0, elevation, azimuth, used in the fix, ephemeris, almanac, carrier frequency) and
 * its own GPS `requestLocationUpdates` (the [GpsLocationSource] pattern, on its looper), so the status flows whatever the
 * map's own listener does (an injected fix stops that one); both are removed when the last holder lets go. T333: a
 * recording holds it status-only (`recording`, [hold]'s `statusOnly`): the callback alone, the recorder's own listener
 * being the one that fixes, and [position] unchanged by it.
 *
 * T429 (ADR 0077): [position] is the one position (`app/Position.kt`), not this listener's own fix. Before it, while the
 * view held the receiver [position] was this GPS-only listener's [lastFix], never aged nor cleared: after a flight, with
 * no GPS fix on the ground, the Horizon view and the Panorama stood on a fix an hour old while the map showed the
 * network's. The listener now offers its fixes to the holder like every other; the GNSS screen still shows the
 * receiver's own satellites ([satellites]).
 *
 * - **Time to first fix** ([ttffMs]) is the app's own: from the first time `MapController` started its device fixes in
 *   this process to the first GPS fix its listener heard ([onDeviceStart], [onDeviceFix]); null (a dash) before that.
 *   The engine's own figure from [GnssStatus.Callback.onFirstFix] is kept beside it ([engineTtffMs], JSON only).
 * - **Injection** (debug, `POST /gnss?case=`): a synthetic status from [GnssCases] replaces the real one in [satellites]
 *   until [clear]; the emulator's GNSS reports one fixed set, so the weak and faulty cases are testable only this way.
 * - **The terrain's horizon** ([horizonAt]): `Horizon.sweep`'s [HorizonProfile] (1 degree bearings from true north, eye
 *   height [Horizon.EYE_HEIGHT_M]) at the phone's position, over T340's merged read ([TerrainRead]: the open maps cell by
 *   cell, the deepest first, then the online source; the Panorama reads the same), worked out on its own thread and
 *   kept until the position moves [HORIZON_MOVE_M]; [HorizonState.reason] says why there is none. T321: up to
 *   [HORIZON_KEEP] are kept (the fix's beside the Horizon view's chosen points), so going back to the fix sweeps nothing.
 *   T340: one made before a map opened or closed, or lacking cells (or none) before the network came back, is swept again.
 *   T397: the Horizon view at a chosen point sweeps under the summit rule (`SummitRule`: the ground raised to a local top
 *   or the feature's tag, the position unchanged); the phone's own position never does, and a kept horizon answers only
 *   a call under the same rule. T430 (ADR 0077): on the ground the sweep reaches the view range ([groundRangeM], the
 *   `viewRange` setting, the Panorama's; `Horizon.windowsTo`), not the 30 km it stopped at before; a kept horizon of another
 *   range is dropped when the setting changes.
 * - T408: **aloft** (the Horizon view looking down from the air): a call with an altitude (`altM`, metres above sea level:
 *   the fix's under Flying or looking down, a chosen point's in debug) stands the observer at that altitude; once it is
 *   [LookDown.AIR_MIN_M] or more above the ground the sweep reaches [LookDown.RANGE_M] over [Horizon.windowsAloft]'s
 *   coarse windows. A kept horizon answers only a call at the same height ([LookDown.sameHeight]) within a distance that
 *   grows with the height ([LookDown.moveThresholdM]); while the next is swept, the last one aloft stands in for it.
 * - T415: **a view following the fix** (`follow`: the Horizon view at the fix, on foot, driving or looking down) is never
 *   cleared: while the next horizon is swept the last one followed since it opened stands in ([standIn]), so nothing blanks between two
 *   sweeps. The sweeps are paced ([SweepPacing]): one at a time, the latest position winning (an ask made while one waits
 *   replaces it); the next no sooner than 1.5 times the last sweep's time after the last start, never under 1 s (5 s while
 *   Flying); on the ground a kept horizon answers within a distance that grows with its nearest ridge (100 m to 1 km).
 *   `GET /horizon` and `GET /gnss` report it as `pacing` ([pacingJson]).
 */
object Gnss {
    /** The horizon is worked out again once the phone is this far from where it was, metres. */
    const val HORIZON_MOVE_M = 100.0

    private val app get() = DystopoApp.instance
    private val holders = LinkedHashSet<String>()
    private var callback: GnssStatus.Callback? = null
    private var listener: LocationListener? = null

    @Volatile var real: List<Satellite> = emptyList()
        private set
    @Volatile var realAt = 0L
        private set
    @Volatile var injected: Pair<String, List<Satellite>>? = null
        private set
    @Volatile var engine: String = "off"
        private set
    @Volatile var error: String? = null
        private set
    val statusCallbacks = AtomicLong()
    val fixes = AtomicLong()

    /** The newest fix of the view's own GPS listener (T429: offered to the one position; [position] reads that). */
    @Volatile var lastFix: Location? = null
        private set

    // ---- time to first fix ----
    @Volatile private var deviceStartAt = 0L
    @Volatile var ttffMs: Long? = null
        private set
    @Volatile var engineTtffMs: Long? = null
        private set

    /** `MapController.startDeviceLocation` registered its listener (the first time counts for [ttffMs]; T384: each one for [searchSince]). */
    fun onDeviceStart() {
        val now = SystemClock.elapsedRealtime()
        if (deviceStartAt == 0L) deviceStartAt = now
        lastStartAt = now
    }

    /** The map's listener heard a GPS fix. */
    fun onDeviceFix() {
        val now = SystemClock.elapsedRealtime()
        if (ttffMs == null && deviceStartAt > 0) ttffMs = now - deviceStartAt
        lastGpsFixAt = now
    }

    // ---- T384: the search for a fix, for the glance view ----

    /** Elapsed realtime of the last start of the map's device fixes (each start, unlike [deviceStartAt]); 0 before one. */
    @Volatile var lastStartAt = 0L
        private set

    /** Elapsed realtime of the last GPS fix the map's listener heard; 0 before one. */
    @Volatile var lastGpsFixAt = 0L
        private set

    /**
     * T384: when this outage began (elapsed realtime): the last GPS fix (the map's listener's, or [otherGpsAt]: a GPS fix
     * the readout took another way, an injected one), else the first start of the device's fixes in this process; null
     * before any. Not [ttffMs], which stops at the first fix: an outage after an hour of fixes counts from its last fix. A
     * restart of the device's fixes (the activity made again at a font or a rotation change, or back from the background)
     * does not start it again: the outage goes on (the emulator showed the time falling back to 0 at a font change).
     */
    fun searchSince(otherGpsAt: Long = 0L): Long? = maxOf(deviceStartAt, lastGpsFixAt, otherGpsAt).takeIf { it > 0L }

    /**
     * T384: the GPS is searching: location permitted, the device's fixes started, and no GPS fix (the map's listener's, or
     * [otherGpsAt]) for [gapMs]. Read with the status the glance view holds ([hold] `glance`, status-only).
     */
    fun searching(gapMs: Long, otherGpsAt: Long = 0L, now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (!permitted() || lastStartAt == 0L) return false
        val last = maxOf(lastGpsFixAt, otherGpsAt)
        return last == 0L || now - last > gapMs
    }

    /** The glance view's hold's name ([hold]): status only, taken while the view is open. */
    const val GLANCE_HOLDER = "glance"

    // ---- holding ----
    val held: Boolean get() = synchronized(holders) { holders.isNotEmpty() }
    fun holders(): List<String> = synchronized(holders) { holders.toList() }

    /** T333: the holders that want the status only (a recording's weak-signal watch), not the view's own fixes. */
    private val statusOnly = HashSet<String>()

    /**
     * T333: whether a holder wants the view's own fixes ([lastFix]): every holder but a status-only one; only then does the
     * view's own GPS listener run (T429: its fixes go to the one position like every listener's).
     */
    val fixHeld: Boolean get() = synchronized(holders) { holders.any { it !in statusOnly } }

    fun statusOnlyHolders(): List<String> = synchronized(holders) { holders.filter { it in statusOnly } }

    /**
     * [who] wants the GNSS status (true) or no longer (false); the callback and the listener follow the set of holders.
     * T333: a [statusOnly] holder (the recording's watch, whose recorder has its own GPS listener) registers the status
     * callback alone; the view's own GPS listener runs only while some other holder holds.
     */
    fun hold(who: String, on: Boolean, statusOnly: Boolean = false) {
        val (before, after) = synchronized(holders) {
            val b = holdLevel()
            if (on) {
                holders += who
                if (statusOnly) this.statusOnly += who else this.statusOnly -= who
            } else {
                holders -= who
                this.statusOnly -= who
            }
            b to holdLevel()
        }
        if (before != after) follow(after)
    }

    /** 0 nothing held, 1 the status only, 2 the status and the view's own fixes. Under the holders' lock. */
    private fun holdLevel(): Int = when {
        holders.isEmpty() -> 0
        holders.all { it in statusOnly } -> 1
        else -> 2
    }

    @Synchronized
    private fun follow(level: Int) {
        when (level) {
            0 -> stop()
            else -> {
                start(fixes = level == 2)
                if (level == 1) listener?.let { l ->
                    runCatching { manager.removeUpdates(l) }
                    listener = null
                }
            }
        }
    }

    fun permitted(context: Context = app): Boolean = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val manager: LocationManager get() = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission") // permitted() first
    @Synchronized
    private fun start(fixes: Boolean) {
        if (!permitted()) {
            error = "no location permission"
            return
        }
        if (callback != null) {
            if (fixes && listener == null) startListener()
            return
        }
        val cb = object : GnssStatus.Callback() {
            override fun onStarted() { engine = "started" }
            override fun onStopped() { engine = "stopped" }
            override fun onFirstFix(ttffMillis: Int) { engineTtffMs = ttffMillis.toLong() }
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                statusCallbacks.incrementAndGet()
                real = convert(status)
                realAt = SystemClock.elapsedRealtime()
            }
        }
        try {
            val m = manager
            if (Build.VERSION.SDK_INT >= 30) m.registerGnssStatusCallback(executor, cb)
            else @Suppress("DEPRECATION") m.registerGnssStatusCallback(cb, Handler(GpsLocationSource.looper))
            callback = cb
            engine = "registered"
            error = null
        } catch (e: SecurityException) {
            error = "location: ${e.message}"
            return
        } catch (e: RuntimeException) {
            error = "${e.javaClass.simpleName}: ${e.message}"
            return
        }
        if (fixes) startListener()
    }

    /** The view's own GPS listener (T333: apart from the status callback, for the holders that want fixes). */
    @SuppressLint("MissingPermission") // permitted() first
    @Synchronized
    private fun startListener() {
        val l = io.github.jasondorjeshort.dystopo.app.tracking.locationListener { loc ->
            fixes.incrementAndGet()
            lastFix = loc
            io.github.jasondorjeshort.dystopo.app.Position.offer(loc, "gnss") // T429
        }
        try {
            val m = manager
            if (m.allProviders.contains(LocationManager.GPS_PROVIDER)) m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, l, GpsLocationSource.looper)
            listener = l
        } catch (e: SecurityException) {
            error = "location: ${e.message}"
        } catch (e: RuntimeException) {
            error = "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    @Synchronized
    private fun stop() {
        callback?.let { runCatching { manager.unregisterGnssStatusCallback(it) } }
        listener?.let { runCatching { manager.removeUpdates(it) } }
        callback = null
        listener = null
        engine = "off"
    }

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-gnss").apply { isDaemon = true } }

    fun convert(s: GnssStatus): List<Satellite> = (0 until s.satelliteCount).map { i ->
        Satellite(
            constellation(s.getConstellationType(i)), s.getSvid(i), s.getCn0DbHz(i).toDouble(),
            s.getElevationDegrees(i).toDouble(), s.getAzimuthDegrees(i).toDouble(), s.usedInFix(i),
            s.hasEphemerisData(i), s.hasAlmanacData(i),
            if (s.hasCarrierFrequencyHz(i)) s.getCarrierFrequencyHz(i).toDouble() else null,
        )
    }

    private fun constellation(type: Int): Constellation = when (type) {
        GnssStatus.CONSTELLATION_GPS -> Constellation.GPS
        GnssStatus.CONSTELLATION_GLONASS -> Constellation.GLONASS
        GnssStatus.CONSTELLATION_GALILEO -> Constellation.GALILEO
        GnssStatus.CONSTELLATION_BEIDOU -> Constellation.BEIDOU
        GnssStatus.CONSTELLATION_QZSS -> Constellation.QZSS
        GnssStatus.CONSTELLATION_IRNSS -> Constellation.IRNSS
        GnssStatus.CONSTELLATION_SBAS -> Constellation.SBAS
        else -> Constellation.UNKNOWN
    }

    // ---- what the view shows ----

    /** The satellites now: the injected case's, else the phone's. */
    val satellites: List<Satellite> get() = injected?.second ?: real

    /** `device` or `injected:<case>`. */
    val source: String get() = injected?.let { "injected:${it.first}" } ?: "device"

    /** Replaces the phone's status with [case]'s ([GnssCases]); false for a name it does not know. */
    fun inject(case: String): Boolean {
        val h = horizonAtPhone()?.profile
        val sats = GnssCases.of(case, h?.let { p -> { az: Double -> p.angleAt(az) } }) ?: return false
        injected = case.trim().lowercase() to sats
        return true
    }

    fun clear() {
        injected = null
    }

    /**
     * T429: a debug fix injected as a GPS one (`POST /location?provider=gps`) reaches this listener's own fix as a real
     * one would (the path the bug of 2026-12-02 took); the map's injection offers it to the one position.
     */
    fun injectFix(loc: Location) {
        fixes.incrementAndGet()
        lastFix = loc
    }

    /**
     * The position the view describes and the check holds still. T429 (ADR 0077): the one position's choice
     * ([io.github.jasondorjeshort.dystopo.app.Position.now]: the newest fix of every listener, this one's included, a GPS
     * fix winning over a network fix while it is younger than 10 s; injected fixes only while injecting; never the terrain
     * estimate), moved up to now under Flying for a GPS fix (T408, T409), never a network fix. Before T429 it was this
     * listener's own GPS fix while the GNSS was held, never aged. Never written to a report.
     */
    fun position(): Location? = io.github.jasondorjeshort.dystopo.app.Position.now()

    /** The fix the summary describes (accuracy, age, height, speed, course): as [position]. */
    fun fix(): Location? = position()

    /** T534: when the position's fix was taken (`elapsedRealtime`, ms), or null without one or its time. */
    fun fixMs(): Long? = io.github.jasondorjeshort.dystopo.app.Position.location()?.elapsedRealtimeNanos?.takeIf { it > 0 }?.let { it / 1_000_000 }

    /** T408: whether the readout's activity is Flying (the pacing's interval and the stand-in's reach). */
    private fun flying(): Boolean = io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity() == io.github.jasondorjeshort.dystopo.model.Activity.AIR

    // ---- the terrain's horizon ----

    /**
     * A horizon at a point, or why there is none ([reason]); [source] what answered in the terrain line's words (T340:
     * [TerrainText.from][io.github.jasondorjeshort.dystopo.app.terrain.TerrainText.from], "offline map", "2 offline maps and
     * the online source").
     */
    class HorizonState(
        val lat: Double, val lon: Double, val profile: HorizonProfile?, val reason: String?, val source: String?, val zoom: Int?, val ms: Long,
        /** T308: the terrain [profile] was swept over, kept for the Horizon view's peaks (`Viewshed.peaks` on the profile). */
        val terrain: io.github.jasondorjeshort.dystopo.dem.Terrain? = null,
        /** T340: the maps open and the network's generation when it was read; null for one not made by a read. */
        val epoch: TerrainRead.Epoch? = null,
        /** T340: what the read took its cells from. */
        val read: TerrainRead.Answered? = null,
        /** T397: the summit rule it was swept under (a chosen point's; null at the phone's position). */
        val summit: io.github.jasondorjeshort.dystopo.dem.SummitRule? = null,
        /** T408: the altitude it was asked for (metres above sea level; null: on foot, eye height). */
        val altM: Double? = null,
        /** T408: swept from the air ([LookDown.aloft]: the long range over coarse windows). */
        val aloft: Boolean = false,
    ) {
        /** T408: the observer's height above the ground it was swept at (eye height on foot), or null without a profile. */
        val heightM: Double? get() = profile?.observerHeightM

        /** T415: when it was made (`elapsedRealtime`, ms). */
        val atMs: Long = SystemClock.elapsedRealtime()

        /** T415: when it was last returned to a caller (`elapsedRealtime`, ms): a stand-in's age counts from here. */
        @Volatile var usedMs: Long = atMs

        /** T534: when it was last asked for or returned to a caller (`elapsedRealtime`, ms): it stands in only since the view's opening ([io.github.jasondorjeshort.dystopo.app.horizon.SkyOpening]). */
        @Volatile var seenMs: Long = atMs

        /** T415: swept for a view following the fix (it may stand in while the next is swept, [standIn]). */
        @Volatile var follow: Boolean = false

        /** T415: the nearest significant ridge, metres ([SweepPacing.nearestRidgeM]), or null. */
        val nearestRidgeM: Double? by lazy { profile?.let { SweepPacing.nearestRidgeM(it.distanceM) } }

        /**
         * T415: how far a call may be from this and still be answered by it, metres: aloft [LookDown.moveThresholdM] by the
         * height; on the ground 100 m, or for a view following the fix ([follow]) a distance that grows with the nearest ridge
         * ([SweepPacing.moveThresholdM]).
         */
        fun moveThresholdM(follow: Boolean): Double =
            if (aloft) LookDown.moveThresholdM(heightM) else if (follow) SweepPacing.moveThresholdM(nearestRidgeM) else LookDown.moveThresholdM(null)

        /** T408: whether this answers a call at [lat], [lon] under [summit] at altitude [altM] ([LookDown]'s cache rules). */
        fun answers(lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, altM: Double?, follow: Boolean = false): Boolean =
            this.summit == summit && io.github.jasondorjeshort.dystopo.horizon.PanoramaReach.sameHeight(this.altM, altM, heightM, exact = !follow) && // T533 (ADR 0085 rule 6): a chosen point's height exactly, the fix's within the band
                TrackStats.distanceM(this.lat, this.lon, lat, lon) < moveThresholdM(follow)

        /** T340: read again now: a map opened or closed since, or the network came back and this one lacks cells (a "none" included). */
        fun stale(now: TerrainRead.Epoch = TerrainRead.epoch()): Boolean = epoch?.stale(now, profile != null && read?.complete != false) == true
    }

    /**
     * T321 (T317's follow-up): the horizons kept, newest use first, at most [HORIZON_KEEP]: the fix's stays beside a chosen
     * point's, so "Back to here" and each hop between points do not sweep the fix again. When one more is swept, the
     * least recently used goes, never the one near the phone's position.
     */
    private val horizons = ArrayList<HorizonState>()
    private val horizonThread = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-gnss-horizon").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    val horizonSweeps = AtomicLong()

    /** T321: how many horizons are kept (the fix's and two chosen points': each holds the terrain it read). */
    const val HORIZON_KEEP = 3

    /** The horizon near the phone's position when one is kept, else the newest kept (the summary's height from the map). */
    val horizon: HorizonState?
        get() {
            val p = position()
            return synchronized(horizons) {
                p?.let { f -> horizons.firstOrNull { it.summit == null && it.altM == null && TrackStats.distanceM(it.lat, it.lon, f.latitude, f.longitude) < HORIZON_MOVE_M } } ?: horizons.firstOrNull()
            }
        }

    /** T321: how many horizons are kept now (`GET /gnss` `horizonsKept`). */
    val horizonsKept: Int get() = synchronized(horizons) { horizons.size }

    /** The horizon at the phone's position (starting its sweep when none is near), or null while it is worked out. */
    fun horizonAtPhone(): HorizonState? {
        val p = position() ?: return null
        return horizonAt(p.latitude, p.longitude, follow = true)
    }

    /**
     * The horizon at [lat], [lon] (starting its sweep when none is kept near), or null while it is worked out. T397:
     * [summit] is a chosen point's rule ([io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.summitRule]; null, the
     * default, for the phone's position and every caller that is not the Horizon view at a chosen point); a kept horizon
     * answers only a call under the same rule.
     */
    fun horizonAt(lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule? = null, altM: Double? = null, follow: Boolean = false): HorizonState? {
        val now = TerrainRead.epoch()
        val rangeM = groundRangeM()
        // T534: back in the app the fix may be the one from before leaving: what is drawn there does not count as drawn since.
        val counts = !follow || io.github.jasondorjeshort.dystopo.app.horizon.SkyOpening.fixCounts(fixMs(), io.github.jasondorjeshort.dystopo.app.horizon.SkyOpening.horizonMs)
        synchronized(horizons) {
            horizons.removeAll { it.stale(now) } // T340: no "none" or partial answer kept past a map opening or closing or the network returning
            horizons.removeAll { !it.aloft && it.profile != null && it.profile.rangeM != rangeM } // T430: the view range changed
            val i = horizons.indexOfFirst { it.answers(lat, lon, summit, altM, follow) } // T408: by height too; T415: farther from a far ridge
            if (i >= 0) {
                val h = horizons.removeAt(i)
                horizons.add(0, h)
                h.usedMs = SystemClock.elapsedRealtime()
                if (counts) h.seenMs = h.usedMs
                if (follow) thresholdM = h.moveThresholdM(true)
                return h
            }
        }
        ask(Ask(lat, lon, summit, altM, follow, if (counts) SystemClock.elapsedRealtime() else 0L))
        // T415: a view following the fix keeps the last horizon it followed until the next is swept (never cleared). T534: one
        // it followed since it was opened; opened again after a move it has none until its own place is swept.
        if (follow) standIn(lat, lon, summit, altM)?.let { standIns.incrementAndGet(); return it }
        // T408: aloft, the last horizon from the air stands in while the next is swept (at 250 m/s the view would blank for
        // the sweep's time every few kilometres otherwise). T534: within the stand-in's 50 km and 2 minutes, as [standIn].
        if (altM != null) synchronized(horizons) { return lastFromAir(horizons, lat, lon, summit, SystemClock.elapsedRealtime(), io.github.jasondorjeshort.dystopo.app.horizon.SkyOpening.horizonMs) }
        return null
    }

    /**
     * T415: the newest horizon followed with a profile, under the same rule and on the same side of on foot and at an
     * altitude, used (answered or stood in) within [SweepPacing.STAND_IN_MAX_AGE_MS] and within [SweepPacing.standInMaxM]
     * (5 km; 50 km aloft or while Flying); or null. Its age counts from its last return, so one slow sweep (minutes cold)
     * never lets it go while the view is open. T534: only one asked for or drawn since the view was opened ([lastFollowedNear]).
     */
    private fun standIn(lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, altM: Double?): HorizonState? {
        val t = SystemClock.elapsedRealtime()
        return synchronized(horizons) {
            lastFollowedNear(horizons + listOfNotNull(lastFollowed), lat, lon, summit, altM, flying(), t, io.github.jasondorjeshort.dystopo.app.horizon.SkyOpening.horizonMs)
        }
    }

    // ---- T415: the pacing ----

    /** A sweep asked for: the latest wins. */
    private class Ask(val lat: Double, val lon: Double, val summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, val altM: Double?, val follow: Boolean,
        /** T534: when it was asked, 0 for a fix from before the view's opening ([HorizonState.seenMs]). */
        val atMs: Long,
    ) {
        fun same(o: Ask): Boolean = summit == o.summit && follow == o.follow && altM == o.altM && TrackStats.distanceM(lat, lon, o.lat, o.lon) < 1.0
    }

    /**
     * T415: the last horizon swept for a view following the fix, kept beside [horizons] so it stands in even when T340's
     * staleness (a map opened or closed, the network back) dropped it from them: it is drawn until the next is swept, never
     * answered as current. One reference: no growth per sweep.
     */
    @Volatile private var lastFollowed: HorizonState? = null

    private val askLock = Any()
    private var asked: Ask? = null
    private var draining = false
    @Volatile private var lastStartMs: Long? = null

    /** T415: the last sweep's time, ms (null before any). */
    @Volatile var lastSweepMs: Long? = null
        private set

    /** T415: asks replaced by a newer one at another place before their sweep started. */
    val sweepsReplaced = AtomicLong()

    /** T415: sweeps held back by the interval (each waited, then swept the latest ask). */
    val sweepsHeld = AtomicLong()

    /** T415: asks that found a kept horizon answering them once their turn came (no sweep). */
    val sweepsSkipped = AtomicLong()

    /** T415: calls answered by the last horizon followed while the next was swept. */
    val standIns = AtomicLong()

    /** T415: the distance the horizon followed last answers within, metres. */
    @Volatile var thresholdM: Double = HORIZON_MOVE_M
        private set

    /** T415: the interval the next sweep following the fix waits for (from the last start), ms. */
    fun intervalMs(): Long = SweepPacing.intervalMs(lastSweepMs, flying())

    private fun ask(a: Ask) {
        synchronized(askLock) {
            asked?.let { if (!it.same(a)) sweepsReplaced.incrementAndGet() }
            asked = a
            if (draining) return
            draining = true
        }
        horizonThread.execute(::drain)
    }

    /** One sweep at a time on [horizonThread]: a follow ask waits out the interval, then the latest ask is swept. */
    private fun drain() {
        try {
            while (true) {
                val first = synchronized(askLock) {
                    asked ?: run {
                        draining = false
                        null
                    }
                } ?: return
                if (first.follow) {
                    val wait = SweepPacing.waitMs(SystemClock.elapsedRealtime(), lastStartMs, intervalMs())
                    if (wait > 0) {
                        sweepsHeld.incrementAndGet()
                        Thread.sleep(wait)
                    }
                }
                val a = synchronized(askLock) { asked.also { asked = null } } ?: continue
                val answered = synchronized(horizons) { horizons.any { it.answers(a.lat, a.lon, a.summit, a.altM, a.follow) } }
                if (answered) {
                    sweepsSkipped.incrementAndGet()
                    continue
                }
                lastStartMs = SystemClock.elapsedRealtime()
                val h = sweep(a.lat, a.lon, a.summit, a.altM)
                h.follow = a.follow
                h.seenMs = a.atMs // T534: a sweep asked for before the view was opened again never stands in
                lastSweepMs = h.ms
                if (a.follow) {
                    thresholdM = h.moveThresholdM(true)
                    if (h.profile != null) lastFollowed = h
                }
                keep(h)
            }
        } catch (t: Throwable) {
            synchronized(askLock) { draining = false }
            throw t
        }
    }

    /** T415: `pacing` in `GET /horizon` and `GET /gnss`: the sweeps, their last time, the interval and the threshold. */
    fun pacingJson(): Map<String, Any?> = linkedMapOf(
        "sweeps" to horizonSweeps.get(), "lastSweepMs" to lastSweepMs, "intervalMs" to intervalMs(), "thresholdM" to Math.round(thresholdM),
        "replaced" to sweepsReplaced.get(), "held" to sweepsHeld.get(), "skipped" to sweepsSkipped.get(), "standIns" to standIns.get(),
        "flying" to flying(), "kept" to horizonsKept,
    )

    private fun keep(h: HorizonState) {
        val p = position()
        synchronized(horizons) {
            horizons.add(0, h)
            while (horizons.size > HORIZON_KEEP) {
                val near = { s: HorizonState -> p != null && s.summit == null && s.altM == null && TrackStats.distanceM(s.lat, s.lon, p.latitude, p.longitude) < HORIZON_MOVE_M }
                val drop = horizons.indexOfLast { !near(it) }.takeIf { it > 0 } ?: (horizons.size - 1)
                horizons.removeAt(drop)
            }
        }
    }

    /** Waits up to [ms] for the horizon at the phone's position (the debug routes). */
    fun awaitHorizon(ms: Long): HorizonState? {
        val until = SystemClock.elapsedRealtime() + ms
        while (true) {
            horizonAtPhone()?.let { return it }
            if (SystemClock.elapsedRealtime() > until || position() == null) return null
            Thread.sleep(100)
        }
    }

    /**
     * T340: the horizon at a point over the merged read ([TerrainRead]: the open maps cell by cell, the deepest first, then
     * the online source), at the zoom of the deepest map holding the point ([TerrainRead.pointZoom]). Before T340 it read one
     * pyramid (`ShadeService.pyramidAt`: the map `PackPrecedence` chose, else the online DEM), so a ring leaving that map
     * found no data, and a place outside every map read online here while the Panorama read the maps alone.
     */
    private fun sweep(lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, altM: Double? = null): HorizonState {
        val t0 = SystemClock.elapsedRealtime()
        horizonSweeps.incrementAndGet()
        val epoch = TerrainRead.epoch()
        fun none(why: String, read: TerrainRead.Answered? = null) = HorizonState(lat, lon, null, why, null, null, SystemClock.elapsedRealtime() - t0, epoch = epoch, read = read, summit = summit, altM = altM)
        return try {
            TerrainRead.open().use { r ->
                if (r.sources.isEmpty()) return none(GnssText.NO_TERRAIN)
                val zoom = r.pointZoom(lat, lon, ShadeTiles.POINT_ZOOM) ?: return none(GnssText.NO_TERRAIN_HERE)
                // T408: with an altitude, the fine window first (the ground under it), then aloft the windows out to 200 km.
                val grids = HashMap<io.github.jasondorjeshort.dystopo.geo.MercatorWindow, io.github.jasondorjeshort.dystopo.dem.ElevationGrid>()
                val read = { w: io.github.jasondorjeshort.dystopo.geo.MercatorWindow -> grids.getOrPut(w) { r.read(w) } }
                // T430 (ADR 0077): on the ground to the view range, the Panorama's (before, 30 km).
                val rangeM = groundRangeM()
                val standing = Horizon.windowsTo(lat, lon, zoom, rangeM)
                var aloft = false
                var heightM = Horizon.EYE_HEIGHT_M
                if (altM != null) {
                    val ground = io.github.jasondorjeshort.dystopo.dem.Terrain.read(listOf(standing[0].first to Double.POSITIVE_INFINITY), read).elevationAt(lat, lon)
                    if (!ground.isNaN()) {
                        heightM = LookDown.heightAboveGround(altM, ground)
                        aloft = LookDown.aloft(heightM)
                    }
                }
                val terrain = io.github.jasondorjeshort.dystopo.dem.Terrain.read(if (aloft) Horizon.windowsAloft(lat, lon, zoom, LookDown.RANGE_M) else standing, read)
                grids.clear()
                val a = r.answered()
                val profile = try {
                    // Aloft no summit rule: the observer is in the air, its eye at the altitude over the bilinear ground.
                    // T546 (ADR 0087 item 2): the record of the visible ground on the Horizon view's one 1 degree sweep (the water).
                    if (aloft) Horizon.sweep(terrain, lat, lon, rangeM = LookDown.RANGE_M, observerHeightM = heightM, record = true)
                    else Horizon.sweep(terrain, lat, lon, rangeM = rangeM, observerHeightM = heightM, summit = summit, record = true)
                } catch (e: IllegalArgumentException) {
                    return none(GnssText.NO_TERRAIN_HERE, a)
                }
                HorizonState(lat, lon, profile, null, a.text, zoom, SystemClock.elapsedRealtime() - t0, terrain, epoch, a, summit, altM, aloft)
            }
        } catch (e: Exception) {
            none("${GnssText.NO_TERRAIN_ERROR} (${e.javaClass.simpleName})")
        }
    }

    /** T430: how far a horizon on the ground reaches, metres: the view range, the Panorama's ([HorizonData.viewRangeM]). */
    fun groundRangeM(): Double = runCatching { io.github.jasondorjeshort.dystopo.app.horizon.HorizonData.viewRangeM() }.getOrDefault(Horizon.DEFAULT_RANGE_M)

    /** T408: a fix's altitude above sea level (metres; the receiver's mean-sea-level figure on API 34, else its altitude), or null. */
    fun altitudeM(l: Location?): Double? = when {
        l == null -> null
        Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude() -> l.mslAltitudeMeters
        l.hasAltitude() -> l.altitude
        else -> null
    }

    // ---- reset assistance data ----

    /** The last reset's answer: true when the phone took it, false when it refused; null before any. */
    @Volatile var lastReset: Boolean? = null
        private set

    /** Asks the GPS to forget its assistance data and fetch it again (the phone may refuse). */
    fun resetAssistance(): Boolean {
        val ok = try {
            val m = manager
            val deleted = m.sendExtraCommand(LocationManager.GPS_PROVIDER, "delete_aiding_data", null)
            runCatching { m.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) }
            runCatching { m.sendExtraCommand(LocationManager.GPS_PROVIDER, if (Build.VERSION.SDK_INT >= 33) "force_psds_injection" else "force_xtra_injection", null) }
            deleted
        } catch (e: SecurityException) {
            false
        } catch (e: RuntimeException) {
            false
        }
        lastReset = ok
        return ok
    }

    // ---- JSON ----

    fun horizonJson(h: HorizonState? = horizon): Map<String, Any?>? = h?.profile?.let { p ->
        val top = p.highest
        linkedMapOf(
            "source" to h.source, "zoom" to h.zoom, "ms" to h.ms, "stepDeg" to p.stepDeg, "eyeHeightM" to p.observerHeightM,
            "groundM" to Math.round(p.groundM), "observer" to p.observer.json() + ("summitRule" to (h.summit != null)), // T397
            "altM" to h.altM?.let { Math.round(it) }, "aloft" to h.aloft, "rangeM" to Math.round(p.rangeM), "heightM" to Math.round(p.observerHeightM), // T408
            "terrainLayers" to h.terrain?.layers?.map { l -> linkedMapOf("zoom" to l.window.zoom, "cells" to l.window.width.toLong() * l.window.height) },
            "nearRingBearings" to h.terrain?.let { t -> p.bearingsRisingWithin(2 * WebMercator.metersPerPixel(p.lat, t.zoom, t.tileSize)) },
            "highestDeg" to r1(p.angleDeg[top]), "highestBearingDeg" to r1(p.bearingDeg(top)),
            "highestDistanceM" to Math.round(p.distanceM[top]), "bearingsWithoutData" to p.bearingsWithoutData,
            "angleDeg" to p.angleDeg.map(::r1),
            "terrain" to h.read?.json(), // T340: the cells by source, the maps and whether the online source gave any
        )
    }

    /** `GET /gnss`: the status, the summary (T429: `summary.position`, the one position it describes), the band line, the horizon and the check. */
    fun json(): Map<String, Any?> {
        val sats = satellites
        val h = horizonAtPhone()
        val fn = h?.profile?.let { p -> { az: Double -> p.angleAt(az) } }
        val s = GnssHealth.summarize(sats)
        val f = fix()
        return linkedMapOf(
            "open" to GnssUi.open, "holders" to holders(), "statusOnly" to statusOnlyHolders(), "listening" to (listener != null), "engine" to engine, "error" to error, "permission" to permitted(), // T333: statusOnly, listening
            "source" to source, "statusCallbacks" to statusCallbacks.get(), "fixes" to fixes.get(),
            "statusAgeMs" to if (realAt == 0L) null else SystemClock.elapsedRealtime() - realAt,
            "summary" to linkedMapOf(
                "inView" to s.inView, "used" to s.used, "best4" to s.best4.map(::r1), "best4Mean" to s.best4Mean?.let(::r1),
                "constellations" to s.constellations.map { it.code }, "bands" to s.bands.map { it.label }, "bandLine" to s.bandLine,
                "accuracyM" to f?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()?.let(::r1),
                "fixAgeMs" to f?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 },
                "position" to io.github.jasondorjeshort.dystopo.app.Position.brief(f), // T429: the one position the summary describes
                "ttffMs" to ttffMs, "engineTtffMs" to engineTtffMs,
            ),
            "bandLine" to (s.bandLine ?: GnssText.BAND_UNKNOWN),
            "satellites" to GnssHealth.listOrder(sats).map { GnssHealth.json(it, fn) },
            "horizon" to horizonJson(h),
            "horizonReason" to if (h == null) (if (position() == null) GnssText.NO_POSITION else GnssText.HORIZON_WORKING) else h.reason,
            "horizonSweeps" to horizonSweeps.get(), "horizonsKept" to horizonsKept, // T321
            "pacing" to pacingJson(), // T415
            "orientation" to io.github.jasondorjeshort.dystopo.app.AppSettings.skyPlot.key,
            "headingDeg" to GnssUi.headingDeg()?.let(::r1),
            "drawn" to GnssUi.drawn,
            "check" to GnssCheck.json(),
            "lastReset" to lastReset,
        )
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0
}

/**
 * T534: whether this may stand in at [lat], [lon]: under the same rule, within [SweepPacing.standsIn]'s limits, and asked for or
 * drawn since [sinceMs] (the view's opening) or this place's own (read again for a map opened or closed).
 */
private fun Gnss.HorizonState.mayStandIn(lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, air: Boolean, nowMs: Long, sinceMs: Long): Boolean {
    val awayM = TrackStats.distanceM(this.lat, this.lon, lat, lon)
    return profile != null && this.summit == summit && SweepPacing.standsIn(nowMs - usedMs, awayM, air) &&
        (seenMs >= sinceMs || awayM < moveThresholdM(true))
}

private fun Gnss.HorizonState.used(nowMs: Long) {
    usedMs = nowMs
    seenMs = nowMs
}

/** T415: the newest of [kept] swept for a view following the fix that stands in at [lat], [lon] ([mayStandIn]), on [altM]'s side of on foot and at an altitude. */
internal fun lastFollowedNear(kept: List<Gnss.HorizonState>, lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, altM: Double?, flying: Boolean, nowMs: Long, sinceMs: Long): Gnss.HorizonState? =
    kept.filter { it.follow && (it.altM == null) == (altM == null) && it.mayStandIn(lat, lon, summit, it.aloft || flying, nowMs, sinceMs) }
        .maxByOrNull { it.atMs }?.also { it.used(nowMs) }

/**
 * T408: the horizon from the air that stands in at [lat], [lon] at [nowMs] (`elapsedRealtime`, ms) while the next is swept, a
 * chosen point's too: the first of [kept] (newest use first) swept aloft under the same rule with a profile. T534: only within
 * [SweepPacing.standsIn]'s 50 km and 2 minutes since its last use (this use renews it, so an open view never loses it to a slow
 * sweep) and only one asked for or drawn since [sinceMs], the view's opening.
 */
internal fun lastFromAir(kept: List<Gnss.HorizonState>, lat: Double, lon: Double, summit: io.github.jasondorjeshort.dystopo.dem.SummitRule?, nowMs: Long, sinceMs: Long): Gnss.HorizonState? =
    kept.firstOrNull { it.aloft && it.mayStandIn(lat, lon, summit, air = true, nowMs, sinceMs) }?.also { it.used(nowMs) }
