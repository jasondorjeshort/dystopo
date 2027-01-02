package io.github.jasondorjeshort.dystopo.app.readout

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Foreground
import io.github.jasondorjeshort.dystopo.app.nav.NavSession
import io.github.jasondorjeshort.dystopo.app.tracking.GpsLocationSource
import io.github.jasondorjeshort.dystopo.app.tracking.Tracking
import io.github.jasondorjeshort.dystopo.model.ActivityProfile
import io.github.jasondorjeshort.dystopo.model.ElevationSource
import io.github.jasondorjeshort.dystopo.readout.CallOut
import io.github.jasondorjeshort.dystopo.readout.CallOutLine
import io.github.jasondorjeshort.dystopo.readout.CallOutStep
import io.github.jasondorjeshort.dystopo.readout.KnownHeights
import io.github.jasondorjeshort.dystopo.readout.PressureSample
import io.github.jasondorjeshort.dystopo.readout.PressureSampleSource
import io.github.jasondorjeshort.dystopo.readout.Readout
import io.github.jasondorjeshort.dystopo.readout.ReadoutEntry
import io.github.jasondorjeshort.dystopo.readout.ReadoutEstimator
import io.github.jasondorjeshort.dystopo.readout.ReadoutOptions
import io.github.jasondorjeshort.dystopo.readout.ReadoutText
import io.github.jasondorjeshort.dystopo.readout.STATION_SOURCE_ID
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.store.LocationFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * T161: the live readout on the phone, around T160's [ReadoutEstimator] (`shared/.../readout/`). One estimator for the
 * app, fed on a thread of its own (it is not thread-safe, and a fix may read a DEM tile):
 *
 * - **Fixes**: the map's device fixes ([onMapFix], from `controls/Heading.onFix`, every fix the location puck shows; a
 *   network fix within [GPS_PRECEDENCE_MS] of a GPS one is skipped, it would pull a walking speed about; T429: the one
 *   position's rule decides, `app/Position.kt`, so a GPS fix the GNSS view's own listener heard counts too) and injected ones
 *   ([onInjectedFix]: `POST /location` and replays, through the recorder's injected source, which carries their
 *   elevation, speed and accuracy; while they flow the map's own fixes are ignored, as the recorder does).
 * - **Pressure**: the [Barometer] ([onSensorPressure]) or a replay's pressure column ([onReplayPressure]); while fixes are
 *   injected the sensor's samples are ignored, so a replay's heights are not fought by the emulator's fixed pressure.
 *   T204: each sample carries its source (`sensor`, `replay`); the estimator takes a change of source (a replay's column
 *   ending and the sensor taking over) or a step past the activity's climb cap as a new barometer offset, never as a
 *   climb, and once the barometer is silent past its staleness window a GNSS or DEM height re-anchors the elevation.
 *   The station's pressure is a prior on the offset ([PressureSource]), not a sample.
 *   The sensor's samples wait for the first fix after a start or a reset: before it the fixes' clock is unknown, and
 *   a sample stamped on the wall clock would put the estimator hours ahead of a replay's file times (the fix round's
 *   stall; the estimator now also starts afresh on a clock that goes back).
 * - **The activity** (T250) is the recording's while a track records ([activity]: the activity the recorder's track
 *   carries, as `Tracking` publishes it, so a recording started with an explicit activity, `POST /tracks/record?activity=`,
 *   or changed while the remembered one stayed, is followed), else T172's remembered one ([AppSettings.trackActivity]),
 *   with its recording profile and the options [AppSettings.readoutOptions]; a change takes effect at the next
 *   [refresh] (the estimator's windows restart, the elevation carries on). Before T250 it was always the remembered
 *   one, so a flight recorded under an explicit flying activity kept a walker's barometer.
 * - **The barometer's mode** (T250, [AppSettings.barometerMode]): Automatic, Always or Never, in the options; a change
 *   takes effect at the next [refresh].
 * - **Along the route**: while navigating, the fix's progress along the navigated line when within its off-route
 *   distance, so the speed on foot and by bike is distance along the route over a long window (T160's `route` source).
 * - **The DEM** is the one point read's (T358: [io.github.jasondorjeshort.dystopo.app.terrain.PointRead], the deepest the phone holds, the network's fetched behind where deeper); with none the elevation runs on GNSS (and the barometer).
 * - **The sea-level pressure** (T173): while the barometer is wanted and present, [PressureSource] fetches the nearest
 *   weather stations' settings for a whole-degree box around the view and [recompute] hands the chosen one to the
 *   estimator as a prior (applied once per report); `GET /readout` › `seaLevelPressure` shows it.
 *
 * T385: the estimator reads on the readout's clock ([ReadoutClock], `docs/PLANNING.md` › the readout's time base): device
 * fixes and the barometer's samples are ordered on elapsed realtime, with a base taken from the phone's clock at the first
 * device fix after a start, a [reset] or injected fixes, so a fix's own time never moves it (before T385 every fix's own
 * time set the offset, and one fix with a wrong time put every later sample that far back and restarted the estimator
 * each time: the finding of 2026-11-26); injected fixes and replays keep their own times (in the past by design), the
 * clock following each. A device fix whose own time is off the phone's is flagged ([ClockLog], the glance view's line)
 * and still used. [debugSkew] moves device fixes' own time for a test (`POST /readout/skew`). T362: each fix and sample
 * is passed with `SystemClock.elapsedRealtime` beside it and the read takes it too, so gaps, the dim and the hold after a
 * clock going back are measured on a clock that no wall-clock change moves; the jump rule is the estimator's
 * ([ReadoutEstimator.isJump]: the position restarts, the height stays); `GET /readout` › `readout` adds `dimReason`,
 * `recent` and `lastRestart`, and `inputs.counts` `dimToggles` (the elevation's dim coming or going, read to read). T177: the climb window
 * ([AppSettings.climbWindowS]) is part of the options, so a change takes effect at the next [refresh] with the window's
 * history kept; `GET /readout` › `bar` reports the switch, the window and each field's `state` and text. The strip
 * ([ReadoutStrip]) calls [refresh] twice a second while shown and draws [snapshot]; `GET /readout` ([json]) mirrors it.
 *
 * T178: the barometer's trend ([PressureWatch]) is apart from the estimator (it never reads the fused elevation or its
 * offset); a replay's pressure column goes to both, the bar's elevation carries the trend's arrow ([StripItem.trend]),
 * and `GET /readout` › `trend` is [PressureWatch.json].
 *
 * T197: a known height ([pin]: the long-press card's "I am at <name>, <height>", Readout settings' "Set my height now",
 * `POST /readout/calibrate`) goes to the estimator's [ReadoutEstimator.pin] on the readout's thread; while it holds
 * the bar draws its mark ([Snapshot.markShown], [PIN_GLYPH]) and `GET /readout` › `pin` reports it. [freshFix] is the
 * fix the long-press card measures its 100 m from.
 *
 * T196: the pressure-fall warning's way down ([WayDownWatch], in `PressureCard.kt`) reads [lastFix] as the walker's
 * position; `GET /readout` › `wayDown` is [WayDownWatch.json].
 *
 * T257: the snapshot's pressure is the last sample as read ([onSensorPressure], [onReplayPressure]), not the
 * estimator's (which takes samples only once a fix has set the clock), so the bar shows it from the first sample and
 * whatever the barometer's mode: the sensor is read while the pressure entry is shown on a phone with a barometer,
 * even where the readout does not use it for the elevation (Never, or Automatic in an aircraft); a dash once no sample
 * came for [PRESSURE_FRESH_MS]. The entry is drawn only on a phone with a barometer or while a replay feeds a pressure
 * column ([pressureDrawn]). A magnetic course reads the WMM's declination at [lastFix] ([ReadoutText.declination]).
 * `GET /readout` › `bar` lists the entries shown (`entries`, `drawn`, `dropped`), `extended`, `course` and `pressure`.
 *
 * T632a, the height with the screen off: the map's listener stops with the screen, so nothing above reaches the estimator
 * then. While somebody asks for the height ([followHeight], a [HeightReason]) and a track records or navigation runs, the
 * recorder's and navigation's own GPS fixes ([onServiceFix]) and the barometer ([Barometer.Reason.HEIGHT]) feed the same
 * estimator, in front too, each fix once ([ReadoutFeed]); the ground is then read held (no fetch with the screen off), and the
 * station's pressure is not fetched. With the app not on screen the inputs are held and run together every 4 s
 * ([InputBatch]), each with its own arrival time; whatever else the readout is asked runs them first. At every input the height ([ReadoutEstimator.height], not the bar's entry, which the
 * user may hide) goes through each asker's [CallOut]. With nobody asking, nothing of this runs.
 * Navigation alone has no foreground service, so Android all but stops its fixes with the screen off; a recording keeps them.
 * `GET /readout` › `height` ([heightJson]); `POST /readout/follow` asks for a test. An injected fix reaches the estimator
 * with the screen off by its own way, so only a real one (`adb emu geo fix`) tests this.
 */
object LiveReadout {
    const val TAG = "DystopoReadout"

    /** A network fix this soon after a GPS one is not used (the map listens to both providers). T429: the one position's rule's. */
    const val GPS_PRECEDENCE_MS = io.github.jasondorjeshort.dystopo.readout.PositionRule.GPS_PRECEDENCE_MS

    /** The map's own fixes and the sensor's pressure are ignored this long after an injected fix or pressure. */
    const val INJECTED_PRECEDENCE_MS = 10_000L

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-readout").apply { isDaemon = true } }

    // Worker thread only.
    private var est: ReadoutEstimator? = null
    private var routeHint: Double? = null
    private var lastFed: LocationFix? = null
    /** T385: the readout's clock (worker thread); [offsetMs] mirrors its offset for other threads. */
    private val clock = io.github.jasondorjeshort.dystopo.readout.ReadoutClock()

    /** What the strip draws and `GET /readout` reports, from the last [refresh]. */
    @Volatile var snapshot: Snapshot? = null
        private set

    /** T385: the readout's clock minus elapsed realtime ([ReadoutClock.offsetMs], set on the worker thread). */
    @Volatile private var offsetMs = 0L

    /** T385: the readout's clock now. */
    private fun clockNow(): Long = SystemClock.elapsedRealtime() + offsetMs

    /** T385: the readout's clock minus the phone's clock, now (the station prior and the pin's clock text convert by it). */
    private fun minusWall(): Long = offsetMs - (System.currentTimeMillis() - SystemClock.elapsedRealtime())

    // T385: the debug skew of device fixes' own time (`POST /readout/skew`), until elapsed [skewUntil].
    @Volatile private var skewMs = 0L
    @Volatile private var skewUntil = 0L

    /** T385: device fixes' own time moved by [ms] for [forS] seconds (debug builds' route; 0 ends it); what is set now. */
    fun debugSkew(ms: Long, forS: Long): Map<String, Any?> {
        skewMs = ms
        skewUntil = if (ms == 0L || forS <= 0) 0L else SystemClock.elapsedRealtime() + forS * 1000
        return skewJson()
    }

    fun skewJson(): Map<String, Any?> {
        val left = skewUntil - SystemClock.elapsedRealtime()
        return linkedMapOf("skewMs" to if (left > 0) skewMs else 0L, "leftS" to if (left > 0) left / 1000 else 0L)
    }
    @Volatile private var lastInjectedAt = 0L
    @Volatile private var lastReplayPressureAt = 0L
    @Volatile private var route: Map<String, Any?> = mapOf("navigating" to false)

    /** The strip is in the composition (set by [ReadoutStrip]). */
    @Volatile var composed = false
        private set
    @Volatile private var hooked = false

    private val counts = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun bump(k: String) { counts.merge(k, 1L, Long::plus) }

    /** One line in `Heading.onFix` (main thread): a fix the location puck shows. */
    fun onMapFix(loc: Location) {
        val app = DystopoApp.instance
        if (app.map.injectedLocation || SystemClock.elapsedRealtime() - lastInjectedAt < INJECTED_PRECEDENCE_MS) { bump("mapFixesIgnoredInjected"); return }
        val now = SystemClock.elapsedRealtime()
        val provider = loc.provider ?: LocationManager.GPS_PROVIDER
        if (provider != LocationManager.GPS_PROVIDER && !io.github.jasondorjeshort.dystopo.app.Position.sameClassAsChosen(loc)) { bump("networkFixesSkipped"); return } // T429: the one position's rule
        val wall = System.currentTimeMillis()
        // T385: the debug skew of the fix's own time, then the clock check; the fix is used whatever it says.
        val l = if (skewUntil != 0L && now < skewUntil) Location(loc).apply { time += skewMs } else loc
        val flag = ClockLog.onFix(l, now, wall)
        if (flag?.off == true) bump("fixesFlaggedUsed")
        val fix = GpsLocationSource.toFix(l, provider)
        feedDevice(ReadoutFeed.From.MAP, fix, now, wall)
    }

    /**
     * T632a: a GPS fix the recorder or navigation heard ([from], any thread), taken only while somebody asks for the
     * height. Their network fixes are not offered: one has no height, and the gap it would close is a real one.
     */
    fun onServiceFix(fix: LocationFix, from: ReadoutFeed.From) {
        if (!feed.wanted(from)) return
        val now = SystemClock.elapsedRealtime()
        if (DystopoApp.instance.map.injectedLocation || now - lastInjectedAt < INJECTED_PRECEDENCE_MS) { bump("serviceFixesIgnoredInjected"); return }
        feedDevice(from, fix, now, System.currentTimeMillis())
    }

    /** One device fix to the estimator, once whoever brings it, stamped on the readout's thread (T385: the readout's clock). */
    private fun feedDevice(from: ReadoutFeed.From, fix: LocationFix, now: Long, wall: Long) {
        val onScreen = Foreground.started
        input(onScreen || from == ReadoutFeed.From.MAP, now) {
            if (!feed.take(from, fix, onScreen)) return@input
            bump(if (from == ReadoutFeed.From.MAP) "mapFixes" else "serviceFixes")
            feedFix(fix.copy(time = clock.deviceFix(fix.elapsedMs, now, wall)), now)
        }
    }

    private val batch = InputBatch()

    /** Runs [block] on the readout's thread: at once, or held with the others while the app is not on screen ([InputBatch]). */
    private fun input(atOnce: Boolean, now: Long, block: () -> Unit) {
        if (atOnce) post(block) else if (batch.add(now, block)) post {}
    }

    /** The estimator while held inputs run, so that the settings are read once for them all. */
    private var batchEstimator: ReadoutEstimator? = null

    /** Runs the held inputs (worker thread), before anything else the thread is given. */
    private fun drain() {
        val held = batch.take()
        if (held.isEmpty()) return
        followState()
        batchEstimator = ensure()
        try {
            for (b in held) runCatching(b).onFailure { Log.w(TAG, "readout input failed", it) }
        } finally {
            batchEstimator = null
        }
    }

    // ---- T632a: the height followed while a track records or navigation runs ----

    private val feed = ReadoutFeed()

    /** One asker: its rule, and who hears the lines. Worker thread. */
    private class Follower(val rule: CallOut, var onLine: (CallOutLine) -> Unit)
    private val followers = java.util.EnumMap<HeightReason, Follower>(HeightReason::class.java)
    private var following = false
    private var barometerFollows = false
    private val lines = ArrayDeque<Map<String, Any?>>()

    /**
     * Follows the height for [reason] while a track records or navigation runs, screen off included, and gives [onLine]
     * (on the readout's thread) each round height passed, [step] apart in the user's units; a null [step] ends it. Any thread.
     */
    fun followHeight(reason: HeightReason, step: CallOutStep?, onLine: (CallOutLine) -> Unit = {}) {
        feed.ask(reason, step != null)
        if (step != null) hook() // injected fixes too, where the strip was never composed
        post {
            val f = followers[reason]
            when {
                step == null -> followers.remove(reason)
                f == null -> followers[reason] = Follower(CallOut(step, AppSettings.units), onLine)
                else -> { f.rule.configure(step, AppSettings.units); f.onLine = onLine }
            }
            followState()
        }
    }

    /** A recording or navigation began or ended ([Tracking], [NavSession]). Any thread; nothing with nobody asking. */
    fun serviceChanged() {
        if (feed.asked) post { followState() }
    }

    /** Whether the height is followed now, with the barometer's reason and the rules' step and units kept to it (worker thread). */
    private fun followState() {
        if (!feed.asked && !following) return
        val now = feed.asked && (Tracking.readyOrNull?.recorder?.recording == true || NavSession.navigator != null)
        if (now != following) {
            following = now
            followers.values.forEach { it.rule.reset() } // another walk: its first height says nothing
        }
        val e = ensure()
        val baro = now && barometerFuses(e.profile, e.options)
        if (baro != barometerFollows) {
            barometerFollows = baro
            Barometer.want(Barometer.Reason.HEIGHT, baro)
        }
        if (now) for (f in followers.values) f.rule.configure(f.rule.step, AppSettings.units)
    }

    /** After every input, which came at [at] (elapsed realtime; worker thread): gives the height to the rules. */
    private fun follow(at: Long) {
        if (batchEstimator == null) followState()
        if (!following) return
        val h = ensure().height(at + offsetMs, at)
        for ((reason, f) in followers) {
            val line = f.rule.onHeight(h) ?: continue
            lines.addLast(line.json() + mapOf("for" to reason.code, "atMs" to System.currentTimeMillis(), "onScreen" to Foreground.started))
            while (lines.size > LINES_KEPT) lines.removeFirst()
            runCatching { f.onLine(line) }.onFailure { Log.w(TAG, "call-out", it) }
        }
    }

    /** `GET /readout` › `height`: who asks, whether it is followed now, the height, the lines passed and the feed's counters. Worker thread. */
    private fun heightJson(): Map<String, Any?> {
        val h = est?.height(clockNow(), SystemClock.elapsedRealtime())
        return linkedMapOf(
            "asked" to feed.reasons, "following" to following, "barometer" to barometerFollows,
            "value" to h?.value?.json(), "fixAgeS" to if (lastFixAt == 0L) null else (SystemClock.elapsedRealtime() - lastFixAt) / 1000,
            "rules" to followers.entries.associate { it.key.code to it.value.rule.json() },
            "lines" to lines.toList(), "feed" to feed.json(),
        )
    }

    /** The lines `GET /readout` keeps. */
    private const val LINES_KEPT = 50
    // end T632a

    /** An injected fix (`POST /location`, a replay), from the recorder's injected source (any thread). */
    fun onInjectedFix(fix: LocationFix) {
        val now = SystemClock.elapsedRealtime()
        lastInjectedAt = now
        if (fix.source != "network" && fix.source != "passive") lastInjectedGpsAt = now // T384: a stand-in for a GPS fix
        bump("injectedFixes")
        post { feedFix(fix.copy(time = clock.injectedFix(fix.time, now)), now) } // T385: its own time
    }

    // T257: the last pressure sample as read (any thread writes, the readout's thread reads).
    @Volatile private var rawHPa: Double? = null
    @Volatile private var rawAt = 0L
    @Volatile private var rawSource: String? = null

    /** T257: a pressure sample older than this (wall clock) reads as a dash in the bar. */
    const val PRESSURE_FRESH_MS = 30_000L

    /** T257: a replay's pressure column keeps the pressure entry drawn this long after its last sample on a phone without a barometer. */
    const val REPLAY_PRESSURE_DRAWN_MS = 60_000L

    private fun raw(hPa: Double, source: String) {
        if (!(hPa in 300.0..1100.0)) return
        rawHPa = hPa
        rawAt = SystemClock.elapsedRealtime()
        rawSource = source
    }

    /** T257: the pressure entry is drawn: the phone has a barometer, or a replay fed a pressure column lately. */
    fun pressureDrawn(): Boolean = Barometer.present ||
        (lastReplayPressureAt != 0L && SystemClock.elapsedRealtime() - lastReplayPressureAt < REPLAY_PRESSURE_DRAWN_MS)

    /** T257: the pressure entry's value from the last sample as read: shown while fresh, a dash once stale, hidden before any. */
    private fun pressureValue(o: ReadoutOptions): io.github.jasondorjeshort.dystopo.readout.ReadoutValue {
        val e = ReadoutEntry.PRESSURE
        val hPa = rawHPa
        return when {
            !o.pressure.shown -> io.github.jasondorjeshort.dystopo.readout.ReadoutValue(e, io.github.jasondorjeshort.dystopo.readout.ValueState.HIDDEN, reason = io.github.jasondorjeshort.dystopo.readout.ReadoutReason.OFF)
            hPa == null -> io.github.jasondorjeshort.dystopo.readout.ReadoutValue(e, io.github.jasondorjeshort.dystopo.readout.ValueState.HIDDEN, reason = io.github.jasondorjeshort.dystopo.readout.ReadoutReason.NO_SAMPLES)
            SystemClock.elapsedRealtime() - rawAt > PRESSURE_FRESH_MS ->
                io.github.jasondorjeshort.dystopo.readout.ReadoutValue(e, io.github.jasondorjeshort.dystopo.readout.ValueState.DASH, source = rawSource, reason = io.github.jasondorjeshort.dystopo.readout.ReadoutReason.SILENT) // T363: the closed set
            else -> io.github.jasondorjeshort.dystopo.readout.ReadoutValue(e, io.github.jasondorjeshort.dystopo.readout.ValueState.SHOWN, hPa, source = rawSource)
        }
    }

    /** A replay's pressure column (`Replay.kt`): [timeMs] on the fixes' clock. */
    fun onReplayPressure(timeMs: Long, hPa: Double) {
        val now = SystemClock.elapsedRealtime()
        lastInjectedAt = now
        lastReplayPressureAt = now
        raw(hPa, "replay") // T257
        bump("replayPressure")
        PressureWatch.onReplayPressure(timeMs, hPa) // T178: the trend takes the replay's column too
        post { ensure().onPressure(PressureSample(timeMs, hPa, PressureSampleSource.REPLAY), now); follow(now) } // T204: the source, so a switch is a new offset; T362: elapsed
    }

    /**
     * A barometer sample ([Barometer], its own thread); [wallMs] on the wall clock. T385: taken back to elapsed realtime
     * (the sensor event's own clock, which [Barometer] moved to the wall clock) and stamped on the readout's clock.
     */
    fun onSensorPressure(wallMs: Long, hPa: Double) {
        if (SystemClock.elapsedRealtime() - lastInjectedAt < INJECTED_PRECEDENCE_MS) { bump("sensorPressureIgnored"); return }
        raw(hPa, "sensor") // T257
        val now = SystemClock.elapsedRealtime() // T362
        val at = now - (System.currentTimeMillis() - wallMs)
        val onScreen = Foreground.started
        if (!onScreen && !batch.pressureWanted(at)) { bump("sensorPressureThinned"); return } // T632a
        input(onScreen, now) {
            if (!clock.known) bump("sensorPressureBeforeClock")
            else { bump("sensorPressure"); ensure().onPressure(PressureSample(clock.at(at), hPa, PressureSampleSource.SENSOR), now); follow(now) }
        }
    }

    /**
     * T477: a source's clock offset learned at its arrival boundary ([Barometer]'s [io.github.jasondorjeshort.dystopo.readout.SourceClock]),
     * [behindMs] how far its clock runs behind; the estimator notes it once and holds that source's later clock-backs.
     */
    fun onSourceClock(source: String, behindMs: Long?, nowElapsedMs: Long) {
        post { ensure().onSourceClock(source, behindMs, nowElapsedMs) }
    }

    /** The strip entered ([on]) or left the composition; starts listening to injected fixes and the foreground once. */
    fun setComposed(on: Boolean) {
        composed = on
        hook()
        refresh()
    }

    @Synchronized private fun hook() {
        if (hooked) return
        hooked = true
        // T229: reached in the first composition (ReadoutStrip), so on a thread of its own, which waits for the tracker; on
        // the main thread before it is ready Tracking.of fails, and this runCatching would leave the readout unhooked for good.
        Thread({ runCatching { Tracking.of(DystopoApp.instance).injected.start { onInjectedFix(it) } }.onFailure { android.util.Log.w("DystopoReadout", "injected fixes not hooked", it) } }, "readout-hook").start()
        CoroutineScope(Dispatchers.Default).launch { Foreground.flow.collect { refresh() } }
    }

    /** Takes the settings as they are now, reads the estimator and updates [snapshot] (on the readout's thread). */
    fun refresh() = post { recompute() }

    /** T177: the bar before the first [refresh] answered: every shown entry a dash. */
    fun placeholder(): List<StripItem> =
        StripText.items(null, AppSettings.readoutOptions(activity()), AppSettings.units, io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.bothUnits, trendSlot = trendSlot(), pressureDrawn = pressureDrawn(), pressure = AppSettings.pressureUnit)

    /** T178: an arrow of the barometer's trend can appear beside the elevation (the switch on, a barometer present). */
    private fun trendSlot(): Boolean = AppSettings.readoutBarometer && Barometer.present

    /** Forgets every input (`POST /readout/reset`, between replays); the settings stay. */
    fun reset(): Map<String, Any?> = call {
        est = null
        routeHint = null
        lastFed = null
        clock.reset() // T385
        snapshot = null
        offsetMs = 0L
        lastInjectedAt = 0L
        lastReplayPressureAt = 0L
        lastFix = null // T197
        lastFixAt = 0L // T384
        lastInjectedGpsAt = 0L
        lastPin = null
        pinEnded = null // T363
        rawHPa = null // T257
        rawSource = null
        counts.clear()
        feed.reset() // T632a
        lines.clear()
        followers.values.forEach { it.rule.reset() }
        bump("resets")
        recompute()
        mapOf("reset" to true)
    }

    /** `GET /readout`: a fresh [snapshot] with the inputs, the sensor and the route. */
    fun json(): Map<String, Any?> {
        val (s, height) = runCatching { call { recompute(); snapshot to heightJson() } }.getOrNull() ?: (null to null)
        val b = Barometer.json()
        return linkedMapOf(
            // T429: the position the readout's glance line names (the one position's choice) and the fix the estimator took last.
            "position" to position()?.let { p -> linkedMapOf("lat" to Math.round(p.lat * 1e6) / 1e6, "lon" to Math.round(p.lon * 1e6) / 1e6, "provider" to p.provider, "ageMs" to p.ageMs, "accuracyM" to p.accuracyM) },
            "lastFed" to lastFix?.let { f -> linkedMapOf("lat" to Math.round(f.lat * 1e6) / 1e6, "lon" to Math.round(f.lon * 1e6) / 1e6, "source" to f.source) },
            "shown" to StripLayout.shown,
            "hiddenBecause" to StripLayout.hiddenBecause,
            "moving" to moving, // T485: the hide rule's input ([StripHide])
            // T177: the bar as drawn: its switch, the climb window, both-units mode and each field's state and text.
            "bar" to linkedMapOf(
                "on" to AppSettings.readoutBar,
                "window" to (s?.options?.climbWindowS ?: AppSettings.climbWindowS).let { w -> linkedMapOf("s" to w, "label" to ReadoutOptions.windowLabel(w)) },
                "windowFilledS" to s?.readout?.climbFilledS?.let { Math.round(it * 10) / 10.0 },
                "bothUnits" to (s?.both ?: false),
                "fields" to s?.items?.map { linkedMapOf("entry" to it.entry.code, "state" to it.state, "text" to it.full, "other" to it.other, "caption" to it.caption, "dimmed" to it.dimmed, "compact" to it.compact, "reason" to it.reason?.code, "mark" to it.marked) }, // T363
                // T257: the entries shown (in the bar's order), those the bar draws now and those it leaves out for room
                // (`courseDegrees` first when the course is drawn as its point alone), the extended readout, the course's
                // north and the pressure behind its entry.
                "entries" to s?.items?.map { it.entry.code },
                "drawn" to s?.items?.take(StripLayout.drawnItems)?.map { it.entry.code }?.takeIf { StripLayout.shown },
                "dropped" to StripLayout.droppedItems.takeIf { StripLayout.shown },
                "extended" to (s?.options ?: AppSettings.readoutOptions(activity())).extended,
                "course" to s?.options?.course?.let { c ->
                    linkedMapOf(
                        "degrees" to c.degrees, "north" to if (c.magnetic) "magnetic" else "true",
                        "declinationDeg" to s.declinationDeg?.let { Math.round(it * 10) / 10.0 },
                        "mark" to when { !c.magnetic -> null; s.declinationDeg != null -> ReadoutText.MAGNETIC_MARK; else -> ReadoutText.TRUE_MARK },
                    )
                },
                "pressure" to linkedMapOf(
                    "drawn" to (s?.pressureDrawn ?: pressureDrawn()), "hPa" to rawHPa?.let { Math.round(it * 100) / 100.0 }, "source" to rawSource,
                    "ageS" to rawHPa?.let { (SystemClock.elapsedRealtime() - rawAt) / 1000 },
                    // T337: the unit it reads in (its own setting) and the reading in it; `hPa` stays the number as measured.
                    "unit" to (s?.pressure ?: AppSettings.pressureUnit).key,
                    "text" to rawHPa?.let { io.github.jasondorjeshort.dystopo.render.UnitFormat.pressure(it, s?.pressure ?: AppSettings.pressureUnit) },
                ),
            ),
            "activity" to (s?.options?.activity ?: activity()).code,
            "activitySource" to activitySource, // T250: `recording` (the recording's activity) or `remembered`
            "remembered" to AppSettings.trackActivity.code,
            "units" to (s?.units ?: AppSettings.units).symbol,
            "options" to s?.options?.let { o -> ReadoutEntry.entries.associate { it.code to o[it].encode() } + mapOf("barometer" to o.barometer.code, "knots" to o.knots) },
            "drawn" to s?.items?.map { it.json() },
            "line" to s?.line,
            "gap" to s?.gapText,
            "text" to s?.let { snap -> ReadoutEntry.entries.associate { e -> e.code to ReadoutText.of(snap.readout[e], snap.options, snap.units, snap.declinationDeg, snap.pressure)?.full } },
            "readout" to s?.readout?.json(),
            "barometerSensor" to b + mapOf(
                "wanted" to (s?.barometerWanted ?: false),
                "source" to when {
                    SystemClock.elapsedRealtime() - lastReplayPressureAt < INJECTED_PRECEDENCE_MS -> "replay"
                    Barometer.listening -> "sensor"
                    else -> null
                },
            ),
            "seaLevelPressure" to PressureSource.json(s?.readout?.counters?.get("priors")), // T173
            "trend" to PressureWatch.json(), // T178: the barometer's trend and the pressure-fall warning
            "pin" to pinJson(s), // T197: the known height set ("I am at", "Set my height now")
            "wayDown" to WayDownWatch.json(), // T196: the way down after the pressure-fall warning
            "route" to route,
            "height" to height, // T632a
            "inputs" to linkedMapOf(
                "counts" to counts.toSortedMap(),
                "clockOffsetMs" to minusWall(), // the readout's clock minus the phone's
                "clockBase" to if (clock.deviceBase) "device" else if (clock.known) "injected" else null, // T385: whose time the clock runs on
                "skew" to skewJson(), // T385: the debug skew of device fixes' own time
                "clockLog" to ClockLog.json(), // why the clock goes back: the chip's time against the phone's, each restart's source
                "injectedRecently" to (lastInjectedAt != 0L && SystemClock.elapsedRealtime() - lastInjectedAt < INJECTED_PRECEDENCE_MS),
                "composed" to composed, "foreground" to Foreground.started,
            ),
            "layout" to StripLayout.json(),
        )
    }

    private fun post(block: () -> Unit) {
        worker.execute {
            try {
                drain() // T632a
                block()
            } catch (e: Exception) {
                Log.w(TAG, "readout task failed", e)
            }
        }
    }

    private fun <T> call(block: () -> T): T = worker.submit(Callable { drain(); block() }).get(5, TimeUnit.SECONDS)

    /**
     * T362: [elapsedMs] is when the fix came on `SystemClock.elapsedRealtime` (the fix itself carries the wall clock's
     * time), so the estimator measures gaps and the dim on a clock no setting moves. A jump (the first fix of a replay far
     * from the last device fix, a network fix after GPS) is the estimator's own rule now ([ReadoutEstimator.isJump]): the
     * position restarts and the height stays; here only the route's hint is dropped and `jumpResets` counted.
     */
    private fun feedFix(fix: LocationFix, elapsedMs: Long) {
        lastFed = fix
        lastFix = fix // T197
        lastFixAt = elapsedMs // T384
        val e = ensure()
        if (e.isJump(fix)) {
            routeHint = null
            bump("jumpResets")
        }
        offsetMs = clock.offsetMs // T385: the clock was set as the fix was stamped (onMapFix, onInjectedFix)
        e.onFix(fix, routeAlong(fix), elapsedMs)
        follow(elapsedMs) // T632a
    }

    /** Progress along the navigated line when the fix is within its off-route distance of it. */
    private fun routeAlong(fix: LocationFix): Double? {
        val nav = NavSession.navigator
        if (nav == null) {
            routeHint = null
            route = mapOf("navigating" to false)
            return null
        }
        val p = runCatching { nav.path.project(fix.lat, fix.lon, routeHint) }.getOrNull() ?: return null
        val on = p.distanceM <= nav.options.offRouteM
        if (on) routeHint = p.alongM
        route = linkedMapOf("navigating" to true, "alongM" to Math.round(p.alongM * 10) / 10.0, "distanceM" to Math.round(p.distanceM * 10) / 10.0, "onRoute" to on)
        return if (on) p.alongM else null
    }

    /**
     * T358 (ADR 0066 build task 4): the ground height by the map's rule, held now with the point's tile fetched behind where the
     * network is deeper ([io.github.jasondorjeshort.dystopo.app.terrain.PointRead.Mode.BEHIND]); never waits for the network on
     * the fix's thread. A deeper tile that lands is read at the estimator's next DEM update (150 m on), not back in time.
     */
    private val dem = io.github.jasondorjeshort.dystopo.app.terrain.PointRead.sampler(io.github.jasondorjeshort.dystopo.app.terrain.PointRead.Mode.BEHIND, "readout")

    /** T632a: with the screen off the same point read, held only: a fix in the pocket fetches nothing. */
    private val demHeld = io.github.jasondorjeshort.dystopo.app.terrain.PointRead.sampler(io.github.jasondorjeshort.dystopo.app.terrain.PointRead.Mode.HELD, "readoutScreenOff")
    private val ground = io.github.jasondorjeshort.dystopo.routing.ElevationSampler { lat, lon -> (if (Foreground.started) dem else demHeld).elevation(lat, lon) }

    /**
     * T250: the activity the readout runs on: the recording's while a track records (the activity its track carries, as
     * [io.github.jasondorjeshort.dystopo.app.tracking.Tracking] publishes it in its UI state), else the remembered one.
     * [activitySource] says which (`recording` or `remembered`), for `GET /readout`.
     */
    fun activity(): io.github.jasondorjeshort.dystopo.model.Activity = recordingActivity() ?: AppSettings.trackActivity

    val activitySource: String get() = if (recordingActivity() != null) "recording" else "remembered"

    private fun recordingActivity(): io.github.jasondorjeshort.dystopo.model.Activity? =
        runCatching { io.github.jasondorjeshort.dystopo.app.tracking.TrackingUiState.ui.takeIf { it.recording }?.activeActivity }.getOrNull()

    /** The estimator on the current activity, profile and options. */
    private fun ensure(): ReadoutEstimator {
        batchEstimator?.let { return it } // T632a
        val a = activity()
        val profile = AppSettings.trackProfile(a)
        val options = AppSettings.readoutOptions(a)
        val e = est
        if (e == null) return ReadoutEstimator(profile, options, ground).also { it.onClockBack = { src, t, latest, el -> ClockLog.onClockBack(src, t, latest, el, minusWall()) }; est = it }
        if (e.profile != profile) e.setProfile(profile, options) else if (e.options != options) e.options = options
        return e
    }

    private fun recompute() {
        val e = ensure()
        val r = e.readout(clockNow(), SystemClock.elapsedRealtime()) // T362: gaps on elapsed time; T385: the readout's clock
        val units = AppSettings.units
        val pressureUnit = AppSettings.pressureUnit // T337
        val o = e.options
        val visible = composed && StripLayout.shown && Foreground.started
        val fusing = visible && barometerUsed(e.profile, o)
        // T257: also read while the pressure entry is shown, whatever the mode (its samples are not fused unless the mode lets them).
        val wanted = fusing || (visible && o.pressure.shown && Barometer.present)
        Barometer.want(wanted)
        // T173: the weather station prior, fetched and fed only while the barometer serves the shown strip.
        PressureSource.tick(fusing && Barometer.present, lastFed, minusWall())?.let { e.onStationPressure(it) }
        if (STATION_SOURCE_ID in r.provenance) PressureSource.credited = true
        val both = io.github.jasondorjeshort.dystopo.app.controls.ScaleBarSettings.bothUnits // T177 (T161's follow-up)
        // T257: the pressure as last read, the declination at the last fix for a magnetic course.
        val withPressure = r.copy(pressure = pressureValue(o))
        val decl = if (o.course.magnetic) lastFix?.let { ReadoutText.declination(it.lat, it.lon, System.currentTimeMillis()) } else null
        val drawnP = pressureDrawn()
        val items = StripText.items(withPressure, o, units, both, PressureWatch.arrow, PressureWatch.arrowLabel, trendSlot(), decl, drawnP, pressureUnit) // T178: the trend's arrow
        // T362: how often the elevation's dim came and went, read to read (the blink the owner saw), for `GET /readout`.
        val dimNow = items.firstOrNull { it.entry == ReadoutEntry.ELEVATION }?.dimmed
        val dimBefore = snapshot?.items?.firstOrNull { it.entry == ReadoutEntry.ELEVATION }?.dimmed
        if (dimNow != null && dimBefore != null && dimNow != dimBefore) bump("dimToggles")
        // T363: when the known height's mark went, for the glance view's last minute.
        if (snapshot?.readout?.barometer?.pinned == true && !withPressure.barometer.pinned) pinEnded = SystemClock.elapsedRealtime() to withPressure.barometer.pinEnd
        snapshot = Snapshot(withPressure, o, units, items, StripText.gap(r.gapS), wanted, both, decl, drawnP, pressureUnit)
        moving = e.isMoving && r.gapS == null // T485
    }

    /**
     * T485: the phone is moving: the estimator's still-or-moving decision ([io.github.jasondorjeshort.dystopo.readout.ReadoutTuning.still],
     * the hysteresis behind the speed's dash: on foot moving above 0.5 m/s and still again below 0.3 m/s, by bike 1.0 and 0.5,
     * on a road 1.5 and 0.5), and no gap in the fixes now. The strip hides while a route card is open and this is false
     * ([StripHide]). Set on the readout's thread at each [refresh].
     */
    @Volatile var moving = false
        private set

    /**
     * The barometer is read while it can serve a shown entry: climb or elevation shown and (T250) the mode Always, or
     * Automatic with an activity that fuses it (its samples also keep the disagreement's comparison going while it is
     * out for one); never in Never.
     */
    fun barometerUsed(p: ActivityProfile, o: ReadoutOptions): Boolean = barometerFuses(p, o) && (o.climb.shown || o.elevation.shown)

    /** The barometer's mode and the activity let it serve the height, whatever entries are shown. */
    private fun barometerFuses(p: ActivityProfile, o: ReadoutOptions): Boolean = when (o.barometer) {
        io.github.jasondorjeshort.dystopo.readout.BarometerMode.NEVER -> false
        io.github.jasondorjeshort.dystopo.readout.BarometerMode.ALWAYS -> true
        io.github.jasondorjeshort.dystopo.readout.BarometerMode.AUTO -> p.elevation == ElevationSource.FUSED
    }

    /** One [refresh]'s result. */
    class Snapshot(
        val readout: Readout,
        val options: ReadoutOptions,
        val units: ContourUnits,
        val items: List<StripItem>,
        val gapText: String?,
        val barometerWanted: Boolean,
        /** T177: the items carry the other unit system's text (the scale bar's both-units mode). */
        val both: Boolean = false,
        /** T257: the WMM's declination at the last fix while the course is magnetic and the model gives one. */
        val declinationDeg: Double? = null,
        /** T257: the pressure entry is drawn ([pressureDrawn]). */
        val pressureDrawn: Boolean = false,
        /** T337: the unit the pressure reads in ([AppSettings.pressureUnit]). */
        val pressure: io.github.jasondorjeshort.dystopo.render.PressureUnit = io.github.jasondorjeshort.dystopo.render.PressureUnit.DEFAULT,
    ) {
        /** The strip as one line of text (what `GET /readout` `line` and the strip's description say); T197: the mark's words last. */
        val line: String? get() = items.takeIf { it.isNotEmpty() }?.let { l ->
            l.joinToString(" · ") { "${it.caption} ${it.full}" + (it.trendLabel?.let { t -> ", pressure $t" } ?: "") } +
                (if (markShown) " · " + KnownHeights.markLabel(readout.barometer.pinnedName) else "")
        }

        /** T197: the bar draws the mark beside the elevation: a pin holds and the elevation is drawn. */
        val markShown: Boolean get() = readout.barometer.pinned && items.any { it.entry == ReadoutEntry.ELEVATION }
    }

    // T197: the known height ("I am at <name>", "Set my height now"; shared `readout/KnownHeights`): the estimator's pin,
    // the last fix the long-press card measures from, and `GET /readout` › `pin`.

    /** The last fix fed to the estimator (any thread reads it). */
    @Volatile var lastFix: LocationFix? = null
        private set

    /** T536: [lastFix], whose age the fix-age entry shows, is a network or passive one, not GPS. */
    val lastFixFromNetwork: Boolean get() = lastFix?.let { !io.github.jasondorjeshort.dystopo.readout.FixKind.of(it.source, "readout").gpsClass } ?: false

    /** T384: when [lastFix] came (elapsed realtime), for its age in the glance view's position line. */
    @Volatile var lastFixAt = 0L
        private set

    /** T384: when the last injected fix that stands in for a GPS fix came (`POST /location` without a network provider, a replay); 0 before one. */
    @Volatile var lastInjectedGpsAt = 0L
        private set

    /**
     * T384: the glance view's position with its provider (`gps`, `network`, `passive`, `debug` for an injected one), its
     * age and accuracy; null before any fix. T429: the one position's choice (`app/Position.kt`, the fix's own age), not
     * the readout's last fed fix, so the glance line and the sky views name one place and one provider.
     */
    fun position(now: Long = SystemClock.elapsedRealtime()): GlanceText.Position? = io.github.jasondorjeshort.dystopo.app.Position.chosenWithLocation()?.let { (f, loc) ->
        GlanceText.Position(f.lat, f.lon, io.github.jasondorjeshort.dystopo.app.Position.provider(loc) ?: f.kind.code, f.ageMs(now), f.accuracyM)
    }

    /** T363: when the mark last went (elapsed realtime) and why (`pinEnd`), for the glance view's last minute; null before. */
    @Volatile var pinEnded: Pair<Long, String?>? = null
        private set

    /** The last pin's result and words, for `GET /readout` › `pin` › `last`. */
    @Volatile private var lastPin: Map<String, Any?>? = null

    /** The last fix when it is at most [FIX_FRESH_MS] old on the fixes' clock, else null. */
    fun freshFix(): LocationFix? = lastFix?.takeIf { clockNow() - it.time <= FIX_FRESH_MS }

    /** A fix older than this is not "here" for the long-press card's "I am at". */
    const val FIX_FRESH_MS = 120_000L

    /** The DEM height at a point (NaN for none), as the estimator reads it: the long-press card's tag check. */
    fun demAt(lat: Double, lon: Double): Double = dem.elevation(lat, lon)

    /**
     * Sets the height to [eleM] (m) with 1-sigma [sigmaM] from [name] (null: typed) on the readout's thread, at the wall
     * clock moved to the fixes' clock, and refreshes the bar. [via] (`menu`, `settings`, `route`) is reported.
     */
    fun pin(name: String?, eleM: Double, sigmaM: Double, via: String): io.github.jasondorjeshort.dystopo.readout.PinResult = call {
        val r = ensure().pin(name, eleM, sigmaM, clockNow())
        bump("pins.$via")
        lastPin = linkedMapOf<String, Any?>(
            "via" to via, "name" to name, "eleM" to eleM, "sigmaM" to sigmaM, "atWallMs" to System.currentTimeMillis(),
            "confirmation" to KnownHeights.confirmation(name, eleM, AppSettings.units),
        ) + r.json()
        recompute()
        r
    }

    /** [pin] off the caller's thread; [done] gets the confirmation line on the main thread (null when it failed). */
    fun pinThen(name: String?, eleM: Double, sigmaM: Double, via: String, done: (String?) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            val line = runCatching { pin(name, eleM, sigmaM, via); KnownHeights.confirmation(name, eleM, AppSettings.units) }
                .onFailure { Log.w(TAG, "pin failed", it) }.getOrNull()
            main.post { done(line) }
        }, "dystopo-pin").apply { isDaemon = true }.start()
    }

    /** `GET /readout` › `pin`: the mark as drawn and the pin behind it. */
    private fun pinJson(s: Snapshot?): Map<String, Any?> {
        val b = s?.readout?.barometer
        val units = s?.units ?: AppSettings.units
        val pinnedAt = b?.pinnedAt
        return linkedMapOf(
            "pinned" to (b?.pinned ?: false),
            "pinnable" to (b?.pinnable ?: false),
            "name" to b?.pinnedName, "eleM" to b?.pinnedEleM, "sigmaM" to b?.pinnedSigmaM, "atMs" to pinnedAt,
            "ageS" to if (s != null && pinnedAt != null) (s.readout.timeMs - pinnedAt) / 1000 else null,
            "offsetSigmaM" to b?.offsetSigmaM?.let { Math.round(it * 100) / 100.0 },
            "holdsUnderM" to b?.pinnedSigmaM?.let { it * 2 },
            "end" to b?.pinEnd,
            "mark" to linkedMapOf(
                "shown" to (s?.markShown ?: false),
                "glyph" to PIN_GLYPH,
                "label" to if (b?.pinned == true) KnownHeights.markLabel(b.pinnedName) else null,
                "detail" to markDetail(s),
                "boundsPx" to StripLayout.markBoundsPx?.map { Math.round(it) },
                "taps" to StripLayout.markTaps,
                "lastTapText" to StripLayout.markLastTap,
            ),
            "fix" to freshFix()?.let { linkedMapOf("lat" to it.lat, "lon" to it.lon, "time" to it.time) },
            "last" to lastPin,
        )
    }

    /** What a tap on the mark says ("Set at Alta Vista, 10:42, 5938 ft"), or null with no pin. */
    fun markDetail(s: Snapshot? = snapshot): String? {
        val b = s?.readout?.barometer ?: return null
        val at = b.pinnedAt ?: return null
        val ele = b.pinnedEleM ?: return null
        return KnownHeights.markDetail(b.pinnedName, clockText(at - minusWall()), ele, s.units)
    }

    /** The phone's clock text for [wallMs] ("10:42", or "10:42 AM" by the phone's setting). */
    fun clockText(wallMs: Long): String =
        android.text.format.DateFormat.getTimeFormat(DystopoApp.instance).format(java.util.Date(wallMs))

    /** The bar's mark: a survey point's triangle, as topographic maps mark a height measured on the ground. */
    const val PIN_GLYPH = "△"
    // end T197
}
