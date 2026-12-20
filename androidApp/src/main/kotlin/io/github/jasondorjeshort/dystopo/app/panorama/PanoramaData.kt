package io.github.jasondorjeshort.dystopo.app.panorama

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.horizon.HorizonData
import io.github.jasondorjeshort.dystopo.app.gnss.GnssText
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.SummitRule
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.horizon.LayeredSkyline
import io.github.jasondorjeshort.dystopo.horizon.NameLevel
import io.github.jasondorjeshort.dystopo.horizon.PanoramaText
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.SkyNames
import io.github.jasondorjeshort.dystopo.horizon.SweepPacing
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T326: what the Panorama draws from, worked out off the main thread (wave 45's choice (f)): the terrain read to the
 * `viewRange` setting on the viewshed's plan ([Viewshed.plan], [Viewshed.terrain]; T430: the Horizon view reads to the same
 * range, `HorizonData.viewRangeM`, at the deepest map's zoom near the point) through T340's merged read ([TerrainRead]: the open maps cell by cell, the deepest first, then the online source,
 * as the Horizon view reads it), the skylines swept round the whole circle at the steps
 * the zoom asks for ([LayeredSkyline.sweep], coarse first so a drag round the circle never waits on a sweep, then the
 * step fine enough for the zoom), and the named peaks within the range tested on the farthest skyline.
 *
 * The scenes of two places are kept ([Place]: the fix's and one other), each keyed by the place within [SAME_PLACE_M],
 * the range and the step; a changed `viewRange` makes a new place and sweeps again. [revision] is Compose state bumped on
 * the main thread when a sweep or the peaks land, so the view reads again. T340: a place read before a map opened or
 * closed, or lacking cells (or none) before the network came back, is dropped and read again ([TerrainRead.Epoch]).
 *
 * T415: at the fix the Panorama and the List follow it without clearing ([requestFix]): the place last drawn ([shownFix])
 * stays until the next is read and swept at every step asked for, with its peaks, then the next swaps in at once. A new
 * place is made once the fix is past the distance its nearest ridge allows ([SweepPacing.moveThresholdM], 100 m to 1 km)
 * and no sooner than the interval after the last ([SweepPacing.intervalMs]: 1.5 times the last place's time, 1 s at least,
 * 5 s while Flying); one place at a time, the next made at the position the fix has once the last is drawn (the latest wins).
 *
 * T430 (ADR 0077 decision 3): the names are read by the Horizon view's rule (`HorizonData.readPeaksAt` with the resolver's
 * purpose): on the ground `NAMES`, the online read included (kept as an area named "Seen from the Panorama, ..."), before T430
 * none; at the fix aloft (Flying, or looking down, and 300 m or more above the ground: the Horizon view's test) `NAMES_ALOFT`,
 * no online read. The range and zoom are the Horizon view's ([HorizonData.namesZoom]).
 *
 * T469 (finding 2026-11-29): at a chosen point the skylines are swept under T397's summit rule ([Place.summit],
 * `HorizonPlace.summitRule`, as the Horizon view's): the observer stands on the summit's top or its tag, not on the bilinear
 * ground metres under it, and its own feature is no peak in view (`Viewshed.peaks`). At the fix, none.
 */
object PanoramaData {
    /** Two requests within this of each other (metres) are the same place. */
    const val SAME_PLACE_M = 100.0

    /** How many places are kept: the fix's and one other. */
    const val KEEP = 2

    var revision by objectStateOf(0)
        private set

    /** Makes the Compose state on the main thread (`MainActivity.onCreate`), before the worker bumps it (T226). */
    fun prepare() {
        revision
        io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.prepare() // T546
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-panorama").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    val sweepsRun = AtomicLong()
    val terrainReads = AtomicLong()

    /** One sweep done: its [stepDeg], the samples and its time (ms), and when it landed after the request (ms). */
    class Sweep(val stepDeg: Double, val samples: Long, val ms: Long, val atMs: Long)

    /**
     * One place's work: the terrain (or why there is none), the tiles and bytes read for it and whether any came from the
     * network (T340: the merged read's [answered]), the skylines by step, the peaks. T469: [summit] the chosen point's
     * summit rule its skylines stand under (null at the fix); a place answers only a request under the same rule.
     */
    class Place(val lat: Double, val lon: Double, val rangeM: Double, val isFix: Boolean, val summit: SummitRule? = null) {
        val createdMs = SystemClock.elapsedRealtime()
        @Volatile var usedMs = createdMs
        @Volatile var terrain: Terrain? = null
        @Volatile var reason: String? = null
        @Volatile var terrainMs = 0L
        @Volatile var tilesRead = 0
        @Volatile var bytesRead = 0L
        @Volatile var demPacks: List<String> = emptyList()
        /** T340: the maps open and the network's generation when the place was made, and what its read took cells from. */
        val epoch: TerrainRead.Epoch = TerrainRead.epoch()
        @Volatile var answered: TerrainRead.Answered? = null
        internal val watched = java.util.concurrent.atomic.AtomicBoolean(false)
        val skylines = java.util.concurrent.ConcurrentHashMap<Double, LayeredSkyline>()
        val sweeps = java.util.concurrent.CopyOnWriteArrayList<Sweep>()
        internal val pending = java.util.concurrent.ConcurrentHashMap.newKeySet<Double>()
        @Volatile var found: List<Peak>? = null
        @Volatile var foundTowns: List<io.github.jasondorjeshort.dystopo.horizon.Town> = emptyList() // T419: read with the peaks
        @Volatile var peakTiles = 0
        @Volatile var peakMaps: List<String> = emptyList() // T352: the maps that gave the names
        @Volatile var peakKinds: List<String> = emptyList() // T396: their kinds (an area reads "downloaded area")
        /** T430: the names' purpose (`names` or `namesAloft`), zoom and the online read's outcome (null: none ran). */
        @Volatile var namesPurpose: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose? = null
        @Volatile var namesZoom: Int? = null
        @Volatile var peakOnline: io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.Result? = null
        @Volatile var peaks: HorizonData.Peaks? = null
        @Volatile var peaksStep: Double? = null
        @Volatile var state: Gnss.HorizonState? = null

        /** T514: the names' layout for this place ([names]), one asked for on the worker, the state carried from the place before (the fix's only). */
        @Volatile var names: Names? = null
        @Volatile var namesAsked: NamesInputs? = null
        @Volatile var namesAskedFor: Any? = null
        @Volatile var carried: SkyNames.State? = null

        /** T546: the water on the record of the view range's sweep ([recordOf]), and the record and class set last asked for. */
        @Volatile var water: io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.Water? = null
        @Volatile internal var waterAsked: Pair<io.github.jasondorjeshort.dystopo.dem.GroundRecord, Boolean>? = null
        @Volatile internal var resweepAsked = false

        /** T340: read again now: a map opened or closed since, or the network came back and this read lacked cells or found none. */
        fun stale(now: TerrainRead.Epoch): Boolean =
            pending.isEmpty() && (terrain != null || reason != null) && epoch.stale(now, terrain != null && answered?.complete != false)

        /** The finest skyline swept so far, or null. */
        val finest: LayeredSkyline? get() = skylines.keys.minOrNull()?.let { skylines[it] }

        fun same(lat: Double, lon: Double, rangeM: Double, summit: SummitRule? = null): Boolean =
            rangeM == this.rangeM && summit == this.summit && TrackStats.distanceM(this.lat, this.lon, lat, lon) <= SAME_PLACE_M

        fun json(): Map<String, Any?> = linkedMapOf(
            "lat" to lat, "lon" to lon, "rangeKm" to rangeM / 1000, "fix" to isFix, "reason" to reason,
            // T469: the observer's ground as the Horizon view's `horizon.observer` reports it (`groundM`, `chosenBy`, ...).
            "observer" to finest?.outer?.let { it.observer.json() + ("summitRule" to (summit != null)) },
            "terrain" to (linkedMapOf<String, Any?>("ms" to terrainMs, "tiles" to tilesRead, "bytes" to bytesRead, "network" to (answered?.online == true), "demPacks" to demPacks,
                "layers" to terrain?.layers?.map { l -> linkedMapOf("zoom" to l.window.zoom, "width" to l.window.width, "height" to l.window.height) }) + (answered?.json() ?: emptyMap()) + (if (terrain == null) mapOf("text" to null) else emptyMap())), // T340: no terrain horizon, no source named
            "sweeps" to sweeps.map { s -> linkedMapOf("stepDeg" to s.stepDeg, "samples" to s.samples, "ms" to s.ms, "atMs" to s.atMs) },
            "pending" to pending.sorted(),
            "peaks" to linkedMapOf("tiles" to peakTiles, "maps" to peakMaps, "read" to found?.size, "candidates" to peaks?.candidates?.size, "testedOnStepDeg" to peaksStep, "ms" to peaks?.ms,
                "purpose" to namesPurpose?.word, "rangeM" to Math.round(rangeM), "zoom" to namesZoom, "online" to peakOnline?.json()), // T430
            "names" to names?.let { n -> linkedMapOf("level" to n.inputs.level.key, "names" to n.layout.names.size, "considered" to n.layout.considered, "ms" to n.layout.ms, "carried" to (carried != null)) },
        )
    }

    // ---- T514: the names' layout ----

    /** T514: what the layout takes from the view: the plot's width (px; the zoom's range follows), px per dp, the level. */
    data class NamesInputs(val widthPx: Double, val dp: Double, val level: NameLevel = NameLevel.DEFAULT)

    /** T514: a layout made for [peaks] (the place's, by identity) and [inputs]: the names ranked for it and laid out. */
    class Names(val inputs: NamesInputs, val peaks: HorizonData.Peaks, val ranked: List<io.github.jasondorjeshort.dystopo.horizon.HorizonLabels.Scored>, val layout: SkyNames.Layout)

    /** T514: layouts made since the app started, and the last one's time (ms) (`GET /panorama` `names`). */
    val layouts = AtomicLong()
    @Volatile var layoutMs: Double? = null
        private set

    /**
     * T514: the names' layout for [p] at [inputs]: the one made when it still answers (the same peaks and inputs), else the
     * last one while a new one is made on the worker (the view draws again when it lands). Main thread; never blocks. Made
     * again on a finer step's peaks, the online names landing, a new place (the map's epoch, the range, a fix past the
     * pacing threshold), the level or the plot's size; each run takes the last layout's state, or the state carried from the
     * fix's place before.
     */
    fun names(p: Place, inputs: NamesInputs): Names? {
        val pk = p.peaks ?: return p.names
        val n = p.names
        if (n != null && n.peaks === pk && n.inputs == inputs) return n
        if (p.namesAsked != inputs || p.namesAskedFor !== pk) { // asked once per peaks and inputs, not once a frame
            p.namesAsked = inputs
            p.namesAskedFor = pk
            worker.execute { layOut(p, inputs) }
        }
        return n
    }

    private fun layOut(p: Place, inputs: NamesInputs) {
        try {
            val pk = p.peaks ?: return
            val n = p.names
            if (n != null && n.peaks === pk && n.inputs == inputs) return
            val prev = n?.layout?.state ?: p.carried
            val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = (NAME_DP * inputs.dp).toFloat() }
            val text = paint.fontMetrics.let { fm -> PanoramaText({ paint.measureText(it).toDouble() }, fm.ascent.toDouble(), fm.descent.toDouble()) }
            val ranked = SkyNames.rank(PeakRim.labels(pk.all, aloft = pk.horizon.aloft, prev = prev), prev)
            val layout = SkyNames.layout(ranked, SkyNames.Space.Lens.of(inputs.widthPx), text, inputs.dp, inputs.level, prev)
            p.names = Names(inputs, pk, ranked, layout)
            layouts.incrementAndGet()
            layoutMs = layout.ms
        } catch (e: Exception) {
            android.util.Log.w("Dystopo", "panorama names failed", e)
        } finally {
            main.post { revision++ }
        }
    }

    private val places = java.util.concurrent.CopyOnWriteArrayList<Place>()

    /** The places kept, most recently used first (`GET /panorama`). */
    val kept: List<Place> get() = places.sortedByDescending { it.usedMs }

    /**
     * The place at ([lat], [lon]) to [rangeM] ([isFix]: the view stands at the phone's fix), its missing [steps] queued in
     * order (the coarse first). Main thread; never blocks. A place of another range is dropped (the setting changed).
     * T469: [summit] a chosen point's rule (`HorizonPlace.summitRule(point)`); ignored at the fix.
     */
    fun request(lat: Double, lon: Double, rangeM: Double, steps: List<Double>, isFix: Boolean, summit: SummitRule? = null): Place {
        places.removeAll { it.rangeM != rangeM }
        val now = TerrainRead.epoch()
        places.removeAll { it.stale(now) } // T340
        if (isFix) return requestFix(lat, lon, rangeM, steps)
        val p = places.firstOrNull { it.same(lat, lon, rangeM, summit) } ?: add(Place(lat, lon, rangeM, isFix, summit))
        p.usedMs = SystemClock.elapsedRealtime()
        queue(p, steps)
        return p
    }

    private fun queue(p: Place, steps: List<Double>) {
        for (s in steps) if (!p.skylines.containsKey(s) && p.pending.add(s)) worker.execute { work(p, s) }
    }

    /** Adds [n], dropping the least used beyond [KEEP] (a chosen point's before the fix's), never [n] nor the place drawn. */
    private fun add(n: Place): Place {
        places += n
        while (places.size > KEEP) {
            val drop = places.filter { it !== n && it !== shownFix }.sortedWith(compareBy<Place> { it.isFix }.thenBy { it.usedMs }).firstOrNull() ?: break
            places.remove(drop)
        }
        return n
    }

    /** T415: the fix's place last drawn (it stays until the next is complete). */
    @Volatile var shownFix: Place? = null
        private set

    /** T415: when the last fix's place was made and how long the one before took to complete (ms). */
    @Volatile private var lastFixAtMs: Long? = null
    @Volatile var lastFixMs: Long? = null
        private set

    /** T415: places made for the fix, frames a new place waited for the interval, and frames the last place stood in. */
    val fixPlaces = AtomicLong()
    val held = AtomicLong()
    val standIns = AtomicLong()

    /** T415: the distance the place drawn answers within, metres. */
    fun thresholdM(p: Place?): Double = SweepPacing.moveThresholdM(p?.finest?.outer?.let { SweepPacing.nearestRidgeM(it.distanceM) })

    /** T415: whether the activity is Flying (the interval's floor and the stand-in's reach). */
    private fun flying(): Boolean = io.github.jasondorjeshort.dystopo.app.readout.LiveReadout.activity() == io.github.jasondorjeshort.dystopo.model.Activity.AIR

    /** T415: the least time between two fix places, ms. */
    fun intervalMs(): Long = SweepPacing.intervalMs(lastFixMs, flying())

    /** T415: complete: read and swept at every step queued, its peaks tested (or no terrain, with its reason). */
    private fun complete(p: Place): Boolean = p.pending.isEmpty() && (p.reason != null || (p.finest != null && p.peaks != null))

    /**
     * T415: the fix's place: the newest one made for the fix when it answers (within [thresholdM] of the place drawn), else a
     * new one once [intervalMs] has passed since the last. Answers the place drawn ([shownFix]) until the newest is complete.
     */
    private fun requestFix(lat: Double, lon: Double, rangeM: Double, steps: List<Double>): Place {
        val t = SystemClock.elapsedRealtime()
        var shown = shownFix?.takeIf { it.rangeM == rangeM && places.contains(it) }
        if (shown == null) shownFix = null
        // A stand-in used lately and near (5 km; 50 km while Flying, as the Horizon view's): a view opened again far off starts afresh.
        if (shown != null && (t - shown.usedMs > SweepPacing.STAND_IN_MAX_AGE_MS || TrackStats.distanceM(shown.lat, shown.lon, lat, lon) > SweepPacing.standInMaxM(flying()))) {
            shown = null
            shownFix = null
        }
        var newest = places.filter { it.isFix && it.rangeM == rangeM }.maxByOrNull { it.createdMs }
        val threshold = maxOf(SAME_PLACE_M, thresholdM(newest?.takeIf { it.finest != null } ?: shown))
        // One place at a time: while the next is read and swept no other is made; once it is drawn, the next is made at the
        // position the fix has then (the latest wins), past the distance and the interval.
        val busy = newest != null && newest !== shown && !complete(newest)
        if (newest == null || (!busy && TrackStats.distanceM(newest.lat, newest.lon, lat, lon) > threshold)) {
            if (shown == null || SweepPacing.waitMs(t, lastFixAtMs, intervalMs()) == 0L) {
                newest = add(Place(lat, lon, rangeM, true).also { it.carried = shown?.names?.layout?.state }) // T514: the names carried while at the fix
                lastFixAtMs = t
                fixPlaces.incrementAndGet()
            } else held.incrementAndGet()
        }
        val target = newest!!
        queue(target, steps)
        if (shown == null || target === shown || complete(target)) target.usedMs = t // the place drawn is the one used last (`kept`'s first)
        if (shown == null || target === shown) {
            shownFix = target // the first place after opening draws as it comes, coarse first
            return target
        }
        if (complete(target)) {
            lastFixMs = target.sweeps.maxOfOrNull { it.atMs } // made to complete, ms: the next interval adapts to it
            shownFix = target
            return target
        }
        // The place drawn stands in while the next is read and swept.
        shown.usedMs = t
        queue(shown, steps)
        standIns.incrementAndGet()
        return shown
    }

    /** T415: `pacing` in `GET /panorama`. */
    fun pacingJson(): Map<String, Any?> = linkedMapOf(
        "fixPlaces" to fixPlaces.get(), "held" to held.get(), "standIns" to standIns.get(), "lastPlaceMs" to lastFixMs,
        "intervalMs" to intervalMs(), "thresholdM" to Math.round(maxOf(SAME_PLACE_M, thresholdM(shownFix))), "sweepsRun" to sweepsRun.get(),
        "kept" to places.size,
    )

    private fun work(p: Place, step: Double) {
        try {
            if (!places.contains(p)) return
            if (p.terrain == null && p.reason == null) readTerrain(p)
            val terrain = p.terrain ?: return
            val t0 = SystemClock.elapsedRealtime()
            // T469; T546 (ADR 0087 item 2): with the water on, the view range's sweep keeps the record of the visible ground at
            // 0.5 and 1 degree.
            val sky = LayeredSkyline.sweep(terrain, p.lat, p.lon, LayeredSkyline.ranges(p.rangeM), step, Viewshed.EYE_HEIGHT_M, p.summit, record = keepsRecord(step))
            sweepsRun.incrementAndGet()
            p.skylines[step] = sky
            p.sweeps += Sweep(step, sky.profiles.sumOf { it.samples }, SystemClock.elapsedRealtime() - t0, SystemClock.elapsedRealtime() - p.createdMs)
            val finestStep = p.skylines.keys.min()
            p.state = Gnss.HorizonState(p.lat, p.lon, p.finest!!.outer, null, p.answered?.text, null, p.terrainMs + (SystemClock.elapsedRealtime() - t0), terrain, p.epoch, p.answered)
            // The peaks: read once per place and range, tested again on each finer skyline.
            if (p.found == null) {
                // T430: the Horizon view's rule: the resolver's purpose (an online read on the ground), its zoom for the range.
                val purpose = io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.names(aloftAt(p, terrain))
                val zoom = HorizonData.namesZoom(p.lat, p.rangeM)
                p.namesPurpose = purpose
                p.namesZoom = zoom
                val read = HorizonData.readPeaksAt(p.lat, p.lon, p.rangeM, zoom, purpose, view = io.github.jasondorjeshort.dystopo.app.horizon.OnlinePeaks.View.PANORAMA)
                p.peakTiles = read.tiles
                p.peakMaps = read.maps
                p.peakKinds = read.kinds
                p.peakOnline = read.online
                p.foundTowns = HorizonData.readTownsAt(p.lat, p.lon, p.rangeM, zoom) // T419
                p.found = read.found
            }
            if (p.peaksStep == null || finestStep < p.peaksStep!!) {
                p.peaks = HorizonData.peaksOn(p.state!!, terrain, p.finest!!.outer, p.found.orEmpty(), p.peakTiles, maps = p.peakMaps, kinds = p.peakKinds, towns = p.foundTowns)
                    .let { pk -> if (p.peakOnline == null) pk else pk.withOnline(p.peakOnline) }
                p.peaksStep = finestStep
            }
            if (io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on) workWater(p) // T546: after the names read, on the finest record
        } catch (e: Exception) {
            android.util.Log.w("Dystopo", "panorama sweep failed", e)
            if (p.terrain == null) p.reason = "${GnssText.NO_TERRAIN_ERROR} (${e.javaClass.simpleName})" // T340: the Horizon view's sentences
        } finally {
            p.pending.remove(step)
            main.post { revision++ }
            if (p.pending.isEmpty() && !(p.epoch.network && p.epoch.reachable) && (p.terrain == null || p.answered?.complete == false)) watch(p)
        }
    }

    // ---- T546: water (ADR 0087) ----

    /** T546: the finest step that keeps the record (ADR 0087 item 2: 0.5 degree, the 1 degree one standing in until it lands). */
    const val RECORD_MIN_STEP_DEG = 0.5

    /** T546: whether a sweep at [step] keeps the record: the water on, and the step [RECORD_MIN_STEP_DEG] or coarser. */
    private fun keepsRecord(step: Double): Boolean = io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on && step >= RECORD_MIN_STEP_DEG

    /** T546: the record the place's water is drawn from: its finest sweep at [RECORD_MIN_STEP_DEG] or coarser that kept one. */
    fun recordOf(p: Place): io.github.jasondorjeshort.dystopo.dem.GroundRecord? =
        p.skylines.keys.filter { it >= RECORD_MIN_STEP_DEG }.sorted().firstNotNullOfOrNull { p.skylines[it]?.ground }

    /**
     * T546: the water [p]'s view draws: worked out on the record now and the class set in force, else asked for on the worker
     * (once per record and class set) while the last one stands (the 1 degree record's until the 0.5 degree one's lands); null
     * with the layer off, before the names read, or with no record. Main thread; never blocks.
     */
    fun water(p: Place): io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.Water? {
        val sw = io.github.jasondorjeshort.dystopo.app.horizon.SkyWater
        if (!sw.on) return null
        val rec = recordOf(p)
        if (rec == null) {
            // Swept while the water was off: the record step swept again with it (once), the skyline the same bit for bit.
            if (p.found != null && !p.resweepAsked && p.skylines.keys.any { it >= RECORD_MIN_STEP_DEG }) {
                p.resweepAsked = true
                worker.execute { workWater(p) }
            }
            return null
        }
        val w = p.water?.takeIf { it.landCover == sw.landCover }
        if (w != null && w.record === rec) return w
        val key = rec to sw.landCover
        if (p.found != null && p.waterAsked != key) {
            p.waterAsked = key
            worker.execute { workWater(p) }
        }
        return w
    }

    /** T546: [p]'s finest record step swept again with the record (on the worker), its skyline replaced; the record, or null. */
    private fun resweep(p: Place): io.github.jasondorjeshort.dystopo.dem.GroundRecord? {
        val terrain = p.terrain ?: return null
        val step = p.skylines.keys.filter { it >= RECORD_MIN_STEP_DEG }.minOrNull() ?: return null
        val sky = LayeredSkyline.sweep(terrain, p.lat, p.lon, LayeredSkyline.ranges(p.rangeM), step, Viewshed.EYE_HEIGHT_M, p.summit, record = true)
        sweepsRun.incrementAndGet()
        p.skylines[step] = sky
        return sky.ground
    }

    /** T546: [p]'s water on its record now (on the worker): read when the record or the class set changed since. */
    private fun workWater(p: Place) {
        val sw = io.github.jasondorjeshort.dystopo.app.horizon.SkyWater
        try {
            if (!places.contains(p) || p.found == null) return
            val rec = recordOf(p) ?: resweep(p) ?: return
            val all = sw.landCover
            p.water?.let { if (it.record === rec && it.landCover == all) return }
            p.waterAsked = rec to all
            val purpose = p.namesPurpose ?: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.NAMES
            p.water = sw.compute(rec, p.lat, p.rangeM, p.namesZoom ?: HorizonData.namesZoom(p.lat, p.rangeM), purpose, aloft = purpose == io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.NAMES_ALOFT)
        } catch (e: Exception) {
            android.util.Log.w("Dystopo", "panorama water failed", e)
        } finally {
            main.post { revision++ }
        }
    }

    /**
     * T340: a place read with no network that lacked cells (or found none) is looked at every [WATCH_MS] while kept, and the
     * view read again once the network is back ([Place.stale]): nothing else asks while the view stands still.
     */
    private fun watch(p: Place) {
        if (!p.watched.compareAndSet(false, true)) return
        val check = object : Runnable {
            override fun run() {
                if (!places.contains(p)) return
                if (p.stale(TerrainRead.epoch())) revision++ else main.postDelayed(this, WATCH_MS)
            }
        }
        main.postDelayed(check, WATCH_MS)
    }

    /**
     * T430: whether the fix's place [p] stands aloft by the Horizon view's test (`HorizonUi.altitudeFor`: Flying or looking
     * down, the fix's altitude; `LookDown.aloft`: 300 m or more above the ground here). A chosen point never is.
     */
    fun aloftAt(p: Place, terrain: Terrain): Boolean {
        if (!p.isFix) return false
        val ui = io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi
        val alt = runCatching { ui.altitudeFor(null, Gnss.position(), ui.lookingDown()) }.getOrNull() ?: return false
        val ground = terrain.elevationAt(p.lat, p.lon)
        return !ground.isNaN() && io.github.jasondorjeshort.dystopo.horizon.LookDown.aloft(io.github.jasondorjeshort.dystopo.horizon.LookDown.heightAboveGround(alt, ground))
    }

    /** T340: how often a place read with no network looks for it, ms. */
    const val WATCH_MS = 2_000L

    /**
     * T340: [p]'s terrain by the merged read ([TerrainRead]), the Horizon view's; where there is none, the Horizon view's own
     * sentences ([GnssText.NO_TERRAIN]: no map and no online source; [GnssText.NO_TERRAIN_HERE]: none at the point). Before
     * T340 it read the offline maps alone and said the viewshed's "No elevation data here: download an offline map...".
     */
    private fun readTerrain(p: Place) {
        val t0 = SystemClock.elapsedRealtime()
        terrainReads.incrementAndGet()
        try {
            TerrainRead.open().use { r ->
                if (r.sources.isEmpty()) {
                    p.reason = GnssText.NO_TERRAIN
                    return
                }
                val terrain = Viewshed.terrain(Viewshed.plan(p.lat, p.lon, p.rangeM)) { w -> r.read(w) }
                val a = r.answered()
                p.answered = a
                p.tilesRead = r.tilesRead
                p.bytesRead = r.bytesRead
                p.demPacks = a.maps
                if (terrain.elevationAt(p.lat, p.lon).isNaN()) p.reason = GnssText.NO_TERRAIN_HERE else p.terrain = terrain
            }
        } finally {
            p.terrainMs = SystemClock.elapsedRealtime() - t0
        }
    }

    /** T340: the plot's line while it has no skyline: the place's sentence, "Reading the terrain..." or "Working out the skyline...". */
    fun waiting(p: Place?): String = when {
        p == null -> GnssText.NO_POSITION
        p.reason != null -> p.reason!!
        p.terrain == null -> PanoramaStrings.READING
        else -> PanoramaStrings.WORKING
    }
}
