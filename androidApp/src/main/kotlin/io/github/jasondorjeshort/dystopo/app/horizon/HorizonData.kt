package io.github.jasondorjeshort.dystopo.app.horizon

import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.aircraft.AircraftText
import io.github.jasondorjeshort.dystopo.aircraft.FeedState
import io.github.jasondorjeshort.dystopo.app.ClockFormat
import io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller
import io.github.jasondorjeshort.dystopo.horizon.HorizonFlights
import io.github.jasondorjeshort.dystopo.horizon.SkyFlight
import io.github.jasondorjeshort.dystopo.horizon.SkyRange
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.online.settled
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.horizon.HorizonSun
import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.Town
import io.github.jasondorjeshort.dystopo.horizon.TownRim
import io.github.jasondorjeshort.dystopo.horizon.TownView
import io.github.jasondorjeshort.dystopo.horizon.SunPath
import io.github.jasondorjeshort.dystopo.horizon.SunSample
import io.github.jasondorjeshort.dystopo.nav.Sun
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * T308: what the Horizon view's Peaks and Sun layers show, worked out from the plot's own horizon ([Gnss.HorizonState]:
 * T307's `Horizon.sweep` at the position, with the terrain it was swept over) and never swept again.
 *
 * - **Peaks** ([peaksFor]): the named peaks of the active pack's `mountain_peak` layer within the profile's range
 *   ([Viewshed.readPeaks], as `ViewshedSession` reads them), each tested against that terrain and profile
 *   ([Viewshed.peaks]'s overload on a `HorizonProfile`); T309: the candidates (in sight or just out of sight, [PeakRim])
 *   listed closest first and ranked for the plot's names ([HorizonLabels.rank]; the screen places them).
 *   Worked out once per horizon on a thread of its own. T378: the `mountain_peak` layer of every open map and of every
 *   downloaded area kept as tiles (its cached vector tiles), T569: asked per tile in the order of the door the map draws from ([inDoorOrder]).
 * - **Sun** ([sunFor]): [SunPath.of] on the profile's `angleAt` for the day shown (today at the point, or [HorizonUi.date]),
 *   so the terrain times are `Sun.onTerrain`'s on the same profile the turn-around clock reaches through
 *   `ShadeTiles.pointAnswer`; over the flat horizon while there is no profile. Kept until the horizon or the day changes.
 * - T317: both work on whatever horizon they are given: the fix's, or a chosen point's ([pointFor]: "Sky from here").
 * - T396: the viewshed (`ViewshedSession`) reads its names through [readPeaksAt] too, and stands a press on a named feature
 *   through [pointFor].
 * - T403: where no offline map and no area answers, both views read the names from the online map as an offline download the
 *   press starts and keep its tiles as an area ([OnlinePeaks]; [readPeaksAt]'s `online`); the Panorama does not (yet).
 * - T425: with no network every read also asks the online map's tiles viewed earlier (the tile cache, [withCache]), and its
 *   coarser cached tiles for what the bands missed ([coarserFromCache]): in flight the map is looked at from z6 to z10.
 * - T430 (ADR 0077 decision 3): the members and the network policy come from the source resolver
 *   ([io.github.jasondorjeshort.dystopo.packs.Holdings.resolve]) per purpose: on the ground `NAMES` (the maps and areas, the
 *   overview, the cache, then an online read), from the air `NAMES_ALOFT` (no online read: ADR 0060's limits). The cache is a
 *   member online too, after the online read where one runs (it takes the cached tiles first and keeps them). The Horizon view
 *   and the Panorama read to the same range ([viewRangeM], the `viewRange` setting) at the same zoom ([namesZoom]).
 */
object HorizonData {
    private val app get() = DystopoApp.instance

    /**
     * The peaks for one horizon: [reason] when there are none to show. T352: [maps] the offline maps whose tiles gave the
     * peak names (in the order they first did; the peaks line names them). T378: [kinds] each one's kind (`map`, `area`),
     * [areaTiles] the tiles areas kept as tiles answered. T403: [online] the online read's ([OnlinePeaks.Result]; null when none ran).
     */
    class Peaks(
        val horizon: Gnss.HorizonState, val all: List<PeakView>, val candidates: List<PeakView>, val ranked: List<HorizonLabels.Scored>, val tiles: Int, val reason: String?, val ms: Long,
        val maps: List<String> = emptyList(), val kinds: List<String> = emptyList(), val areaTiles: Int = 0, val online: OnlinePeaks.Result? = null,
        /** T419: the towns read and tested ([TownRim.views]), those in sight closest first ([TownRim.candidates]) and ranked ([TownRim.rank]). */
        val townsTested: List<TownView> = emptyList(), val towns: List<TownView> = emptyList(), val townsRanked: List<HorizonLabels.Scored> = emptyList(),
    ) {
        /** A candidate's score entry (null when not a candidate). */
        fun scoreOf(p: PeakView): HorizonLabels.Scored? = ranked.firstOrNull { it.label.ref === p }

        /** T419: these peaks with the kept online read's outcome [r]. */
        fun withOnline(r: OnlinePeaks.Result?): Peaks = Peaks(horizon, all, candidates, ranked, tiles, reason, ms, maps, kinds, areaTiles, r, townsTested, towns, townsRanked)
    }

    @Volatile var peaks: Peaks? = null
        private set

    /** T415: the peaks read before [peaks], kept so the skyline they belong to may stay up while the next ones are read. */
    @Volatile private var before: Peaks? = null
    @Volatile private var peaksPending: Gnss.HorizonState? = null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-horizon-peaks").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
    val peakRuns = AtomicLong()

    /**
     * The peaks on [h] (starting their reading when not yet read), or null while they are read. T408: aloft, the last peaks
     * read from the air stand in while the next are read (as the horizon does, `Gnss.horizonAt`). T534: only those of a horizon
     * drawn since the view was opened, never the last place's over the new land.
     */
    fun peaksFor(h: Gnss.HorizonState): Peaks? {
        peaksKept(h)?.let { return it }
        if (peaksPending !== h) {
            peaksPending = h
            worker.execute {
                val r = read(h)
                before = peaks
                peaks = r
                if (peaksPending === h) peaksPending = null
            }
        }
        return if (h.aloft) peaks?.takeIf { it.horizon.aloft && it.horizon.summit == h.summit && SkyOpening.drew(it.horizon) } else null
    }

    // ---- T514: the round plot's names ----

    /**
     * T514: what the round plot's layout takes from the view: the plot's centre and radius (px), px per dp, looking down and
     * the rim past the level ([RimGeometry]'s), [turning] (the Phone orientation: the plot turns under upright names) and
     * the turn the layout is made at, [here] (the view at the phone's position: the state is carried from one horizon to
     * the next), the level.
     */
    data class RimInputs(
        val cx: Double, val cy: Double, val radius: Double, val dp: Double, val down: Boolean, val beyondDeg: Double,
        val turning: Boolean, val rotationDeg: Double, val here: Boolean, val level: io.github.jasondorjeshort.dystopo.horizon.NameLevel = io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT,
    ) {
        fun geometry(): io.github.jasondorjeshort.dystopo.horizon.RimGeometry =
            io.github.jasondorjeshort.dystopo.horizon.RimGeometry(cx, cy, radius, rotationDeg, dp, down, beyondDeg)
    }

    /** T514: a round plot's layout made for [peaks] (by identity) and [inputs]: the names ranked for it and laid out. */
    class RimNames(val inputs: RimInputs, val peaks: Peaks, val ranked: List<HorizonLabels.Scored>, val layout: io.github.jasondorjeshort.dystopo.horizon.SkyNames.Layout)

    @Volatile var rimNames: RimNames? = null
        private set
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) } // lazy: the unit tests load this object without a looper
    @Volatile private var rimAsked: Pair<RimInputs, Peaks>? = null

    /** T514: the round plot's layouts made since the app started and the last one's time (ms) (`GET /horizon` `names`). */
    val rimLayouts = AtomicLong()
    @Volatile var rimLayoutMs: Double? = null
        private set

    /**
     * T514: the round plot's names for [pk] at [inputs]: the layout made when it still answers, else one is made on the
     * peaks' worker and the last stands meanwhile when it was made for the same peaks or both stand at the phone's position
     * (null otherwise: no names until it lands, a few milliseconds). Main thread.
     */
    fun rimNamesFor(pk: Peaks, inputs: RimInputs): RimNames? {
        val n = rimNames
        if (n != null && n.peaks === pk && n.inputs == inputs) return n
        // Back at a turn or an orientation laid out before (North up after the Phone orientation): that layout again.
        kept(pk, inputs)?.let { rimNames = it; return it }
        val asked = rimAsked
        if (asked == null || asked.first != inputs || asked.second !== pk) {
            rimAsked = inputs to pk
            worker.execute { rimLayOut(pk, inputs) }
        }
        return n?.takeIf { rimStands(it.peaks, it.inputs.here, pk, inputs.here) }
    }

    /**
     * T514: whether the names laid out for [last] stand while [pk]'s are laid out: the same peaks, or both at the phone's
     * position ([lastHere], [here]). T534: then only those of a horizon drawn since the view was opened.
     */
    internal fun rimStands(last: Peaks, lastHere: Boolean, pk: Peaks, here: Boolean): Boolean =
        last === pk || (lastHere && here && SkyOpening.drew(last.horizon))

    /**
     * T514: the round plot's last layouts (the newest last, at most [RIM_KEPT]): turning back to an orientation or a turn
     * shows the layout made there, and a new layout starts from the state of the one made for the same orientation.
     */
    private val rimKept = java.util.ArrayList<RimNames>()
    private const val RIM_KEPT = 8

    private fun kept(pk: Peaks, inputs: RimInputs): RimNames? = synchronized(rimKept) { rimKept.lastOrNull { it.peaks === pk && it.inputs == inputs } }

    /**
     * T514: the state a new layout starts from: of the layouts at the same peaks, or carried while both stand at the phone's
     * position (dropped on a chosen point), the newest made for the same orientation (North up, or Phone at the nearest
     * turn), else the newest.
     */
    private fun rimPrev(pk: Peaks, inputs: RimInputs): io.github.jasondorjeshort.dystopo.horizon.SkyNames.State? = synchronized(rimKept) {
        val ok = rimKept.filter { it.peaks === pk || (it.inputs.here && inputs.here) }
        fun turn(a: Double, b: Double) = kotlin.math.abs(((a - b) % 360 + 540) % 360 - 180)
        val same = ok.filter { it.inputs.turning == inputs.turning && it.inputs.down == inputs.down }
        (if (inputs.turning) same.minByOrNull { turn(it.inputs.rotationDeg, inputs.rotationDeg) } else same.lastOrNull() ?: ok.lastOrNull())?.layout?.state
            ?: ok.lastOrNull()?.layout?.state
    }

    private fun rimLayOut(pk: Peaks, inputs: RimInputs) {
        try {
            val n = rimNames
            if (n != null && n.peaks === pk && n.inputs == inputs) return
            if (rimAsked?.let { it.first != inputs || it.second !== pk } == true) return // a newer request stands
            val prev = rimPrev(pk, inputs)
            val dp = inputs.dp
            val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = (12 * dp).toFloat() }
            val fm = paint.fontMetrics
            val text = io.github.jasondorjeshort.dystopo.horizon.PanoramaText({ paint.measureText(it).toDouble() }, fm.ascent.toDouble(), fm.descent.toDouble())
            val g = inputs.geometry()
            val ranked = io.github.jasondorjeshort.dystopo.horizon.SkyNames.rank(PeakRim.labels(pk.all, aloft = pk.horizon.aloft, prev = prev), prev)
            val space = io.github.jasondorjeshort.dystopo.horizon.SkyNames.Space.Rim(
                g, if (inputs.turning) io.github.jasondorjeshort.dystopo.horizon.SkyNames.TURN_ARC_DEG else 0.0, ringLabels(g, dp),
            )
            val layout = io.github.jasondorjeshort.dystopo.horizon.SkyNames.layout(ranked, space, text, dp, inputs.level, prev)
            val made = RimNames(inputs, pk, ranked, layout)
            synchronized(rimKept) {
                // T515: a level change lays the names out once: the other levels' layouts go (their state carried in this one).
                rimKept.removeAll { it.peaks !== pk && !(it.inputs.here && inputs.here) || it.inputs == inputs && it.peaks === pk || it.inputs.level != inputs.level }
                rimKept += made
                while (rimKept.size > RIM_KEPT) rimKept.removeAt(0)
            }
            rimNames = made
            rimLayouts.incrementAndGet()
            rimLayoutMs = layout.ms
            mainHandler.post { HorizonUi.namesLanded++ } // the view draws them at once
        } catch (e: Exception) {
            android.util.Log.w("Dystopo", "horizon names failed", e)
        }
    }

    /** T514: the ring labels' boxes on [g] (and the rim's own past the level), as the round plot draws them (12 dp): the names keep off them. */
    fun ringLabels(g: io.github.jasondorjeshort.dystopo.horizon.RimGeometry, dp: Double): List<io.github.jasondorjeshort.dystopo.horizon.RimBox> {
        val ringPaint = android.graphics.Paint().apply { textSize = (12 * dp).toFloat() }
        val rfm = ringPaint.fontMetrics
        val out = ArrayList<io.github.jasondorjeshort.dystopo.horizon.RimBox>()
        for (el in listOf(0.0) + io.github.jasondorjeshort.dystopo.horizon.LookDown.RINGS) {
            val label = io.github.jasondorjeshort.dystopo.horizon.LookDown.ringLabel(el, g.down)
            out += g.ringLabel(if (g.down) -el else el, ringPaint.measureText(label).toDouble(), rfm.ascent.toDouble(), rfm.descent.toDouble())
        }
        if (g.beyondDeg > 0) {
            val label = io.github.jasondorjeshort.dystopo.horizon.LookDown.rimLabel(g.beyondDeg, g.down)
            out += g.ringLabel(if (g.down) g.beyondDeg else -g.beyondDeg, ringPaint.measureText(label).toDouble(), rfm.ascent.toDouble(), rfm.descent.toDouble(), io.github.jasondorjeshort.dystopo.horizon.RimGeometry.RIM_LABEL_DEG)
        }
        return out
    }

    /** T415: [h]'s peaks when they are read and kept, never starting a read. */
    fun peaksKept(h: Gnss.HorizonState): Peaks? = peaks?.takeIf { it.horizon === h } ?: before?.takeIf { it.horizon === h }

    /**
     * T408: how far the peak names reach on [h]: [LookDown.NAMES_M] aloft, else the horizon's range. T430 (ADR 0077): on the
     * ground that is the view range ([viewRangeM]), the Panorama's; before, the plot's 30 km.
     */
    fun namesRangeM(h: Gnss.HorizonState?): Double = when {
        h?.aloft == true -> io.github.jasondorjeshort.dystopo.horizon.LookDown.NAMES_M
        else -> h?.profile?.rangeM ?: viewRangeM()
    }

    /**
     * T430 (ADR 0077; the owner, 2026-12-02: no mountains in the Horizon view, peaks 63 miles away in the Panorama): how far
     * both sky views read the terrain and the names on the ground, metres: the `viewRange` setting (10, 30 or 100 km).
     */
    fun viewRangeM(): Double = io.github.jasondorjeshort.dystopo.app.AppSettings.viewRangeKm * 1000.0

    /** T430: the zoom both sky views read the names at for [rangeM] ([Viewshed.peakZoom]: z12 near, coarser to the range). */
    fun namesZoom(lat: Double, rangeM: Double): Int = Viewshed.peakZoom(lat, rangeM)

    /** T430: the online member now (`OnlineTiles.onlineMember`), null with no source set: the resolver's input. */
    fun onlineMember(): io.github.jasondorjeshort.dystopo.packs.Holdings.Online? = runCatching { app.tiles.online?.onlineMember() }.getOrNull()

    /** T430: the resolver's answer for [purpose] now (ADR 0077 decision 3). */
    fun resolve(purpose: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose): io.github.jasondorjeshort.dystopo.packs.Holdings.Resolved =
        io.github.jasondorjeshort.dystopo.packs.Holdings.resolve(purpose, onlineMember())

    /** Waits up to [ms] for [h]'s peaks (the debug route). */
    fun awaitPeaks(h: Gnss.HorizonState, ms: Long): Peaks? {
        val until = SystemClock.elapsedRealtime() + ms
        while (true) {
            peaksFor(h)?.let { return it }
            if (SystemClock.elapsedRealtime() > until) return null
            Thread.sleep(100)
        }
    }

    private fun read(h: Gnss.HorizonState): Peaks {
        val t0 = SystemClock.elapsedRealtime()
        peakRuns.incrementAndGet()
        fun none(why: String, tiles: Int = 0, online: OnlinePeaks.Result? = null) = Peaks(h, emptyList(), emptyList(), emptyList(), tiles, why, SystemClock.elapsedRealtime() - t0, online = online)
        val profile = h.profile ?: return none(HorizonText.PEAKS_NO_TERRAIN)
        val terrain = h.terrain ?: return none(HorizonText.PEAKS_NO_TERRAIN)
        return try {
            // T403: the view shows because the user opened it or chose a point (the screen and the debug route ask, never the
            // background), so the names no offline source holds are read online and kept.
            // T408: aloft the names reach 120 km from the open maps and the downloaded areas only (no online read at that range, ADR 0060).
            // T430: the purpose names the rule (the resolver's members), the range and zoom are the Panorama's on the ground.
            val range = namesRangeM(h)
            val purpose = io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.names(h.aloft)
            val read = readPeaksAt(h.lat, h.lon, range, namesZoom(h.lat, range), purpose)
            if (read.tiles == 0) return none(HorizonText.noPeakNames(read.online?.reason), online = read.online)
            // T419: the towns and cities from the same sources, after the peaks (an online read the peaks started kept whole
            // tiles, so their `place` layer is read from them too; the towns start no read of their own).
            val towns = readTownsAt(h.lat, h.lon, range, namesZoom(h.lat, range))
            peaksOn(h, terrain, profile, read.found, read.tiles, t0, read.maps, read.kinds, read.areaTiles, towns).let { p ->
                if (read.online == null) p else p.withOnline(read.online)
            }
        } catch (e: Exception) {
            android.util.Log.w("Dystopo", "horizon peaks failed", e)
            none("${HorizonText.PEAKS_NO_MAP} (${e.javaClass.simpleName})")
        }
    }

    // ---- T352: the peak read steps past a map with none ----

    /**
     * One vector source the peak read may ask for one tile: its [name] (a map's, or an area's as its Offline maps row shows it,
     * T378), [kind] (an offline map, a downloaded area kept as tiles, the world overview) and its tile read. T569: [box]
     * the ground it answers for in that tile (a map's clipped at its box; null: the whole tile), [held] the door says it holds
     * the tile, so it has answered even with nothing in it; [peaks] it has the peak layer: a map without one says nothing
     * of the peaks there, so its tile has not answered ([Ground]).
     */
    class PeakMap(val name: String, val kind: io.github.jasondorjeshort.dystopo.packs.Holdings.Kind = io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.MAP, val online: Boolean = false,
        val box: io.github.jasondorjeshort.dystopo.packs.PackBounds? = null, val held: Boolean = false, val peaks: Boolean = true, val tile: (Int, Int, Int) -> ByteArray?,
    ) {
        /** [PeakRead.kinds]' word: the kind's, or T403's [OnlinePeaks.KIND] for a kept online read. */
        val word: String get() = if (online) OnlinePeaks.KIND else kind.word
    }

    /**
     * What a peak read found: [found] the peaks, [tiles] the tile places some map answered (0: no offline map with peak
     * names here), [maps] the maps whose tiles held peaks, in the order they first did; T378: [kinds] each of [maps]' kind
     * (`map`, `area`, `overview`; T403: `online` for a kept online read), [areaTiles] the tiles an area kept as tiles answered.
     * T403: [unanswered] the tiles no source answered (what an online read fetches), [online] that read's outcome (null: none ran).
     */
    data class PeakRead(
        val found: List<io.github.jasondorjeshort.dystopo.dem.Peak>, val tiles: Int, val maps: List<String>, val kinds: List<String> = emptyList(), val areaTiles: Int = 0,
        val unanswered: List<OnlinePeaks.Tile> = emptyList(), val online: OnlinePeaks.Result? = null,
        /** T430: the resolver's answer the read took its members from (null: a read not made by [readPeaksAt]). */
        val resolved: io.github.jasondorjeshort.dystopo.packs.Holdings.Resolved? = null,
        /** T569: the ground the read's tiles answered for. */
        val ground: Ground? = null,
    )

    /**
     * T569: which ground the tiles of a names read answered for, so that a peak of a coarser tile does not count where a finer
     * one says that there is none (T624: one that names others may leave it out: [sameSummit]). A tile answers for the ground in it (not for
     * what its buffer reaches), a map's clipped one inside the map's box, and only as far from [lat], [lon] as its zoom is read
     * ([Viewshed.peakBandM]; [zoom], the coarsest, to [rangeM]). One read, one thread.
     */
    class Ground(private val lat: Double, private val lon: Double, private val rangeM: Double, private val zoom: Int) {
        private class Answer(val box: io.github.jasondorjeshort.dystopo.packs.PackBounds?, val named: Boolean)

        private val tiles = HashMap<OnlinePeaks.Tile, MutableList<Answer>>()
        private val zooms = java.util.TreeSet<Int>()

        /** A source answered tile z/x/y, for the ground in [box] (null: all of it); [named]: its peaks are the read's. */
        fun add(z: Int, x: Int, y: Int, box: io.github.jasondorjeshort.dystopo.packs.PackBounds?, named: Boolean) {
            tiles.getOrPut(OnlinePeaks.Tile(z, x, y)) { ArrayList(1) } += Answer(box, named)
            zooms += z
        }

        fun reachM(z: Int): Double = if (z <= zoom) rangeM else minOf(rangeM, Viewshed.peakBandM(lat, z))

        /** Whether a tile of zoom [from] or finer answered for the ground at [plat], [plon] and none of its copies there names a peak (T624). */
        fun saysNone(plat: Double, plon: Double, from: Int): Boolean {
            val away = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, plat, plon)
            return zooms.tailSet(from).any { z ->
                if (away > reachM(z)) return@any false
                val here = tiles[tileOf(plat, plon, z)].orEmpty().filter { a -> a.box == null || plat in a.box.minLat..a.box.maxLat && plon in a.box.minLon..a.box.maxLon }
                here.isNotEmpty() && here.none { it.named }
            }
        }
    }

    private fun tileOf(lat: Double, lon: Double, z: Int) = OnlinePeaks.Tile(
        z, kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(lon, z)).toInt().mod(1 shl z), kotlin.math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(lat, z)).toInt(),
    )

    /** T403: a kept online read's tiles ([OnlinePeaks], under a route of their own, in no pick): the row's [name], the tiles its manifest lists and their read. */
    class KeptPeaks(val name: String, val holds: (Int, Int, Int) -> Boolean, val tile: (Int, Int, Int) -> ByteArray?)

    /**
     * T569 (ADR 0089 item 5): the sources that hold tile z/x/y, in the order of the door the map draws from
     * ([io.github.jasondorjeshort.dystopo.app.HeldTiles.at]: the pick of the tile's block, the other copies that hold it whole), so a
     * peak that a map and an area both hold has the name and height the map shows, once; an area is read from the copies its
     * tiles lie under, whatever server is set now. Then the [kept] online reads, a map's clipped tile, the world overview last.
     * [maps] name the maps' copies. The tiles only browsed are not here: [withCache].
     */
    fun inDoorOrder(held: io.github.jasondorjeshort.dystopo.app.HeldTiles, maps: List<io.github.jasondorjeshort.dystopo.packs.Holdings.Holding>, kept: List<KeptPeaks> = emptyList()): (Int, Int, Int) -> List<PeakMap> = { z, x, y ->
        val whole = ArrayList<PeakMap>()
        val rest = ArrayList<PeakMap>()
        for (t in held.at(io.github.jasondorjeshort.dystopo.packs.Holdings.Role.VECTOR, z, x, y)) {
            if (t.how == io.github.jasondorjeshort.dystopo.app.HeldTile.How.BROWSED) continue
            val map = maps.firstOrNull { it.id in t.holders }
            val m = PeakMap(map?.name ?: held.nameOf(t), map?.kind ?: io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.AREA, box = map?.vector?.bounds?.takeIf { t.clipped }, held = true, peaks = if (map != null) map.vector?.peaks != false else namesPeaks(t)) { _, _, _ -> t.bytes }
            if (t.clipped || t.how == io.github.jasondorjeshort.dystopo.app.HeldTile.How.OVERVIEW) rest += m else whole += m
        }
        whole + kept.filter { it.holds(z, x, y) }.map { PeakMap(it.name, io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.AREA, online = true, tile = it.tile) } + rest
    }

    /** T572a: whether an area's tile with no peak in it says that there is none: only when it is known which layers it has. The world overview's always. */
    private fun namesPeaks(t: io.github.jasondorjeshort.dystopo.app.HeldTile): Boolean =
        t.how == io.github.jasondorjeshort.dystopo.app.HeldTile.How.OVERVIEW || t.schema.let { it == io.github.jasondorjeshort.dystopo.areas.MapSchema.PUBLIC || it == io.github.jasondorjeshort.dystopo.areas.MapSchema.OUTDOORS }

    /**
     * A tile read over [candidates] (the sources that may hold tile z/x/y, in the door's order, [inDoorOrder]): each in
     * turn until one whose tile holds a named feature of [classes] in its `mountain_peak` layer; a source whose tile has none
     * is stepped past (a fine map with its peaks thinned or left out must not hide a coarser map's). Counts into [tiles] each
     * place some source answered, into [maps] the source that gave the peaks and into [areaTiles] the tiles an area answered.
     */
    class PeakTiles(private val candidates: (Int, Int, Int) -> List<PeakMap>, private val classes: Set<String>, private val layer: String = PEAK_LAYER, private val ground: Ground? = null) : (Int, Int, Int) -> ByteArray? {
        var tiles = 0
            private set
        var areaTiles = 0
            private set
        /** The sources that gave peaks, in the order they first did, with [PeakMap.word]. */
        val maps = LinkedHashMap<String, String>()
        /** T403: the tiles no source answered, in the order they were asked (what an online read fetches). */
        val unanswered = ArrayList<OnlinePeaks.Tile>()

        override fun invoke(z: Int, x: Int, y: Int): ByteArray? {
            var answered = false
            for (m in candidates(z, x, y)) {
                val b = m.tile(z, x, y)
                val named = b != null && hasPeaks(b, classes, layer)
                if (named || m.peaks && (b != null || m.held)) ground?.add(z, x, y, m.box, named)
                if (b == null) continue
                answered = true
                if (m.kind == io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.AREA) areaTiles++
                if (named) {
                    tiles++
                    maps.putIfAbsent(m.name, m.word)
                    return b
                }
            }
            if (answered) tiles++ else unanswered += OnlinePeaks.Tile(z, x, y)
            return null
        }
    }

    /** The peaks' vector layer. */
    const val PEAK_LAYER = "mountain_peak"

    /**
     * Whether vector tile [bytes] holds a named feature of [classes] in its `mountain_peak` layer ([Viewshed.readPeaks]'s test);
     * T419: or in [layerName] (`place` for the towns, [TownRim.LAYER]).
     */
    fun hasPeaks(bytes: ByteArray, classes: Set<String>, layerName: String = PEAK_LAYER): Boolean {
        val layer = runCatching {
            io.github.jasondorjeshort.dystopo.mvt.MvtDecoder.decode(io.github.jasondorjeshort.dystopo.search.LayerFilter.filter(bytes, setOf(layerName))).layer(layerName)
        }.getOrNull() ?: return false
        return layer.features.any { f -> f.properties["class"]?.asText() in classes && !f.properties["name"]?.asText().isNullOrBlank() }
    }

    /**
     * The named peaks within [rangeM] of [lat], [lon] at [zoom] (null: the round plot's default) over [candidates], read as
     * [Viewshed.readPeaks] reads them, zoom by zoom. T569: each zoom has a pick of its own, so a coarser zoom's copy may spell a
     * summit otherwise: T624: its peak counts unless a finer zoom gave that summit ([sameSummit]; a finer tile thinned by rank
     * may leave it out); a finer tile with none hides nothing (T352).
     */
    fun readPeaks(candidates: (Int, Int, Int) -> List<PeakMap>, lat: Double, lon: Double, rangeM: Double, zoom: Int?, classes: Set<String> = Viewshed.PEAK_CLASSES): PeakRead {
        val coarsest = zoom ?: Viewshed.peakZoom(lat, rangeM)
        val ground = Ground(lat, lon, rangeM, coarsest)
        val read = PeakTiles(candidates, classes, ground = ground)
        val found = ArrayList<io.github.jasondorjeshort.dystopo.dem.Peak>()
        for (z in maxOf(coarsest, FINEST_NAMES_ZOOM) downTo coarsest) {
            val finer = found.size
            val at = Viewshed.readPeaks(read, lat, lon, ground.reachM(z), z, classes, finest = z)
            for (p in at) {
                if (listed(found, finer, at, p)) continue
                if (found.none { it.name == p.name && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(it.lat, it.lon, p.lat, p.lon) < 200 }) found += p
            }
        }
        return PeakRead(found, read.tiles, read.maps.keys.toList(), read.maps.values.toList(), read.areaTiles, read.unanswered.toList(), ground = ground)
    }

    /** The finest zoom the names are read at, near the point ([Viewshed.readPeaks]). */
    private const val FINEST_NAMES_ZOOM = 12

    /**
     * T403: the online reads kept on this phone, whose tiles search and the map leave out. T569: each from the copies its own
     * tiles lie under ([io.github.jasondorjeshort.dystopo.app.areas.Areas.copiesOf]), another server set or not. No index: the
     * tiles are read where a sky view asks (ADR 0071: never at a start or in the background).
     */
    private fun keptPeaks(): List<KeptPeaks> {
        val areas = io.github.jasondorjeshort.dystopo.app.areas.Areas
        val reader = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).heldReader
        return runCatching { areas.all().filter { areas.keptWhole(it) && OnlinePeaks.isPeakRecord(it) } }
            .onFailure { android.util.Log.w("Dystopo", "horizon peaks: kept names not read", it) }.getOrDefault(emptyList())
            .mapNotNull { r ->
                val item = runCatching { areas.manifest(r.id)?.tiles(OnlinePeaks.ROUTE) }.getOrNull()?.takeIf { it.tiles.isNotEmpty() } ?: return@mapNotNull null
                val copies = areas.copiesOf(r, OnlinePeaks.ROUTE)
                KeptPeaks(r.name, { z, x, y -> item.tiles[z]?.contains(x, y) == true }) { z, x, y ->
                    reader.settled { copies.firstNotNullOfOrNull { c -> reader.read(c, z, x, y, item.ext)?.takeIf { it.isNotEmpty() } } }?.let(io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher::gunzipIfNeeded)
                }
            }
    }

    /**
     * The peaks line's last sentence, naming the maps that gave the names ([Peaks.maps]; ADR 0031: built in alpha): "Names
     * from the offline map wide.", "Names from the offline maps fine and wide.", "Names from 3 offline maps."; null for none.
     * T396: [kinds] each one's kind ([PeakRead.kinds]): an `area` reads "downloaded area" ("Names from the downloaded area
     * Paradise tiles.", "Names from the offline map wide and the downloaded area Paradise tiles."); a missing kind reads as a map.
     * T403: the kept online reads ([OnlinePeaks.KIND]) are not named one by one: "Names from the online map, kept on this phone.",
     * after the others: "Names from the offline map wide and the online map, kept on this phone."
     */
    fun namesFrom(maps: List<String>, kinds: List<String> = emptyList()): String? {
        // T425: the tile cache's names, after the others: "Names from the map viewed earlier.", "Names from the offline map
        // wide and the map viewed earlier."
        val cached = maps.indices.filter { kinds.getOrNull(it) == CACHE_KIND }
        if (cached.isNotEmpty()) {
            val rest = maps.indices.filter { it !in cached }
            val others = namesFrom(rest.map { maps[it] }, rest.map { kinds.getOrNull(it) ?: "" }) ?: return HorizonText.NAMES_CACHE
            return others.removeSuffix(".") + " and " + HorizonText.NAMES_CACHE.removePrefix("Names from ")
        }
        val online = maps.indices.filter { kinds.getOrNull(it) == OnlinePeaks.KIND }
        if (online.isNotEmpty()) {
            val rest = maps.indices.filter { it !in online }
            val others = namesFrom(rest.map { maps[it] }, rest.map { kinds.getOrNull(it) ?: "" }) ?: return HorizonText.NAMES_ONLINE
            return others.removeSuffix(".") + " and " + HorizonText.NAMES_ONLINE.removePrefix("Names from ")
        }
        val area = maps.indices.map { kinds.getOrNull(it) == AREA }
        fun word(i: Int) = if (area[i]) "downloaded area" else "offline map"
        return when (maps.size) {
            0 -> null
            1 -> "Names from the ${word(0)} ${maps[0]}."
            2 -> if (area[0] == area[1]) "Names from the ${word(0)}s ${maps[0]} and ${maps[1]}." else "Names from the ${word(0)} ${maps[0]} and the ${word(1)} ${maps[1]}."
            else -> when {
                area.all { it } -> "Names from ${maps.size} downloaded areas."
                area.none { it } -> "Names from ${maps.size} offline maps."
                else -> "Names from ${maps.size} offline maps and downloaded areas."
            }
        }
    }

    /** T396: [PeakRead.kinds]' word for an area kept as tiles (`Holdings.Kind.AREA`'s). */
    private val AREA = io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.AREA.word

    /** [block] on the maps of the tile service, held for the read so a map opening or closing meanwhile closes nothing under it. */
    private fun <T> withMaps(block: ((Int, Int, Int) -> List<PeakMap>) -> T): T = app.leaseTiles().use { app.tiles.let { t -> block(inDoorOrder(t.held, t.packs.holdings(), keptPeaks())) } }

    /**
     * T326: the named peaks of the open maps within [rangeM] of [lat], [lon] (at [zoom], else the round plot's default),
     * and the tiles read: the Panorama reads them once per place and range (its `viewRange`, to 100 km; [Viewshed.peakZoom]).
     * T352: through [PeakTiles] (stepping past a tile with no peaks) under the tile service's lease. T378: the areas kept as
     * tiles too, T569: every source in the door's order. Any thread but the UI one (the sky views' own workers call it). T403:
     * where the network is a member ([purpose]'s, T430: the Horizon view, the Panorama and the viewshed on the ground) reads what
     * no offline source answered from the online map and keeps it ([OnlinePeaks.read]; [label] names the kept area: the point's
     * name; [view] the view whose read keeps it).
     *
     * T430 (ADR 0077 decision 3): the members are the resolver's for [purpose]. The tile cache ("viewed earlier", T425) is one
     * online too: after the online read where it runs (that read takes the cached tiles first and keeps them pinned), else after
     * the offline sources; then its coarser tiles for what the bands missed ([coarserFromCache]).
     */
    fun readPeaksAt(
        lat: Double, lon: Double, rangeM: Double, zoom: Int?, purpose: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose = io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.NAMES,
        label: String? = null, view: OnlinePeaks.View = OnlinePeaks.View.HORIZON,
    ): PeakRead {
        val res = resolve(purpose)
        var read = withMaps { readPeaks(it, lat, lon, rangeM, zoom) }
        // T403: the tiles no offline source answered, read from the online map as a download the press starts and kept
        // ([OnlinePeaks]); then the names again from every source, the kept tiles among them.
        var online: OnlinePeaks.Result? = null
        if (res.network && read.unanswered.isNotEmpty()) {
            val r = OnlinePeaks.read(lat, lon, rangeM, read.unanswered, label, view) // T421: [view] names the kept row
            online = r
            if (r.keptTiles > 0) read = withMaps { readPeaks(it, lat, lon, rangeM, zoom) }
        }
        // T425, T430: the map viewed earlier for what is still unanswered (or every time no online read ran), and its coarser tiles.
        if (res.cache && (read.unanswered.isNotEmpty() || online == null)) {
            val cache = cachedVector()
            if (cache != null) read = withMaps { maps -> coarserFromCache(readPeaks(withCache(maps, cache), lat, lon, rangeM, zoom), cache, lat, lon, rangeM, zoom ?: Viewshed.peakZoom(lat, rangeM)) }
        }
        return read.copy(online = online, resolved = res)
    }

    // ---- T425: the map viewed earlier (the online tile cache), offline ----

    // ---- T546: the water's tiles (ADR 0087 item 6) ----

    /**
     * T546: a tile read over [candidates] (the sources in the door's order, as the names read asks them) answering the
     * first source that holds the tile, peaks or not (the water's classes are in every tile); [sources] those that answered
     * (name to [PeakMap.word]), in the order they first did.
     */
    class ClassTiles(private val candidates: (Int, Int, Int) -> List<PeakMap>) : (Int, Int, Int) -> ByteArray? {
        val sources = LinkedHashMap<String, String>()

        override fun invoke(z: Int, x: Int, y: Int): ByteArray? {
            for (m in candidates(z, x, y)) {
                val b = m.tile(z, x, y) ?: continue
                if (b.isEmpty()) continue
                sources.putIfAbsent(m.name, m.word)
                return b
            }
            return null
        }
    }

    /**
     * T546 (ADR 0087 item 6): [block] over the vector tiles the names read reads for [purpose], with no new online read: the
     * open maps and the areas kept as tiles (the online names kept as an area among them) under the tile service's lease,
     * then the map viewed earlier where the resolver lets the purpose read it. Any thread but the UI one.
     */
    fun <T> withClassTiles(purpose: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose, block: (ClassTiles) -> T): T {
        val cache = if (resolve(purpose).cache) cachedVector() else null
        return withMaps { maps -> block(ClassTiles(if (cache == null) maps else withCache(maps, cache))) }
    }

    /** T546: the Horizon view's water, by horizon (the last few), and the horizons whose water is being worked out. */
    private val waters = java.util.WeakHashMap<Gnss.HorizonState, SkyWater.Water>()
    private val watersPending = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Gnss.HorizonState, Boolean>())

    /**
     * T546: [h]'s water ([SkyWater.compute] on its 1 degree sweep's record), starting it on the peaks' worker (after the peaks
     * read queued before it, so the online names it keeps are read too) when not yet worked out for the class set in force;
     * null meanwhile, or with the layer off or no record. Any thread.
     */
    fun waterFor(h: Gnss.HorizonState?): SkyWater.Water? {
        if (h == null || !SkyWater.on) return null
        val profile = h.profile ?: return null
        val record = profile.ground ?: return null
        val all = SkyWater.landCover
        synchronized(waters) {
            waters[h]?.takeIf { it.landCover == all }?.let { return it }
            if (!watersPending.add(h)) return waters[h]?.takeIf { it.landCover == all }
        }
        worker.execute {
            try {
                val range = profile.rangeM
                val w = SkyWater.compute(record, h.lat, range, namesZoom(h.lat, range), io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.names(h.aloft), h.aloft)
                synchronized(waters) { waters[h] = w }
            } catch (e: Exception) {
                android.util.Log.w("Dystopo", "horizon water failed", e)
            } finally {
                synchronized(waters) { watersPending.remove(h) }
                SkyWater.changed()
            }
        }
        return null
    }

    /** T546: [h]'s water when worked out, never starting it (`GET /horizon`), and whether it is being worked out. */
    fun waterKept(h: Gnss.HorizonState?): Pair<SkyWater.Water?, Boolean> = synchronized(waters) {
        if (h == null) null to false else waters[h]?.takeIf { it.landCover == SkyWater.landCover } to (h in watersPending)
    }

    /** T425: [PeakRead.kinds]' word for the names the tile cache gave (`Holdings.Kind.CACHE`'s). */
    val CACHE_KIND = io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.CACHE.word

    /** T425: the cache's name in [PeakRead.maps] (its line reads [HorizonText.NAMES_CACHE], never this). */
    const val CACHE_NAME = "viewed earlier"

    /** T425: the coarsest zoom the cache is read at for names (the map's world view of a flight shows z6 and up). */
    const val CACHE_MIN_ZOOM = 6

    /**
     * T425: the online map's vector tiles the phone holds ([io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher.cachedOnly]:
     * viewed earlier, at their current or a pinned version), never the network; null with no online source set.
     */
    private fun cachedVector(): ((Int, Int, Int) -> ByteArray?)? {
        val fetcher = runCatching { io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).fetcher }.getOrNull() ?: return null
        return { z, x, y ->
            if (io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.covers(z, x, y)) null else runCatching { // T434: a roads row's tiles are routing data, not the map viewed earlier
                fetcher.cachedOnly(io.github.jasondorjeshort.dystopo.areas.AreaManifest.ROUTE_OSM, "$z/$x/$y.pbf")
                    ?.let(io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher::gunzipIfNeeded)
            }.getOrNull()
        }
    }

    /** T425: [maps] with the tile cache asked last (after the world overview: what was viewed is where it is). */
    fun withCache(maps: (Int, Int, Int) -> List<PeakMap>, cache: (Int, Int, Int) -> ByteArray?): (Int, Int, Int) -> List<PeakMap> {
        val member = PeakMap(CACHE_NAME, io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.CACHE, tile = cache)
        return { z, x, y -> maps(z, x, y) + member }
    }

    /**
     * T425: the peaks [read] lacks, from the tile cache at the zooms coarser than the read's finest down to [CACHE_MIN_ZOOM],
     * each over the whole range: in flight the map is looked at from z6 to z10, so the cache holds no z12 tile near the
     * point and the read's bands found nothing; the coarser tiles carry the names the map showed (thinned: the larger peaks).
     * T569: a peak does not count where a finer tile (a viewed one too) answered for the ground it stands on and names none
     * ([Ground.saysNone]). T624: where the finer tile names others it may have left this one out, so the peak counts unless
     * it is a summit already found ([listed]: a second copy's spelling adds no second name). A name already found within
     * [SAME_PEAK_M] is the same peak (a coarse tile may place it past a clipped map's box). The cache's tiles answered count into [PeakRead.tiles].
     */
    fun coarserFromCache(read: PeakRead, cache: (Int, Int, Int) -> ByteArray?, lat: Double, lon: Double, rangeM: Double, zoom: Int, classes: Set<String> = Viewshed.PEAK_CLASSES): PeakRead {
        val found = ArrayList(read.found)
        var tiles = read.tiles
        var gave = false
        val zooms = ArrayList<Int>()
        val viewed = HashMap<OnlinePeaks.Tile, Boolean>() // T624: and whether the tile names a peak
        for (z in minOf(11, maxOf(zoom, 12) - 1) downTo CACHE_MIN_ZOOM) {
            val here = HashMap<OnlinePeaks.Tile, ByteArray>()
            val at = Viewshed.readPeaks({ tz, tx, ty -> if (tz != z) null else cache(tz, tx, ty)?.also { here[OnlinePeaks.Tile(tz, tx, ty)] = it } }, lat, lon, rangeM, z, classes)
            val finer = found.size
            if (here.isNotEmpty()) { tiles += here.size; zooms += z }
            for (p in at) {
                if (read.ground?.saysNone(p.lat, p.lon, z) == true || zooms.any { it > z && viewed[tileOf(p.lat, p.lon, it)] == false }) continue
                if (listed(found, finer, at, p)) continue
                if (found.any { it.name == p.name && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(it.lat, it.lon, p.lat, p.lon) < SAME_PEAK_M }) continue
                found += p
                gave = true
            }
            // A tile's peaks may all lie past the range: only one that gave none is decoded again.
            val gives = at.mapTo(HashSet()) { tileOf(it.lat, it.lon, z) }
            for ((t, b) in here) viewed[t] = t in gives || hasPeaks(b, classes)
        }
        cacheZooms = zooms.toList()
        if (!gave) return read.copy(tiles = tiles)
        val maps = read.maps.toMutableList()
        val kinds = read.kinds.toMutableList()
        if (CACHE_NAME !in maps) { maps += CACHE_NAME; kinds += CACHE_KIND }
        return read.copy(found = found, tiles = tiles, maps = maps, kinds = kinds)
    }

    /** T425: the same name within this many metres is one peak (a coarse tile places it to a few hundred metres). */
    const val SAME_PEAK_M = 1500.0

    /**
     * T624: two names within this many metres are one summit, whatever their heights. Measured on the tiles around Rainier,
     * Mont Blanc and Glacier, z7 to z12: a coarser tile places a summit within 38 m of the finest (99 of 100).
     */
    const val SAME_SUMMIT_M = 200.0

    /**
     * T624: and within this many of one height ([SAME_HEIGHT_M]): a summit moved in the map's data between two copies lay up to
     * 282 m off, its height the same, and Columbia Crest and Mount Rainier, one top, are 232 m apart. Kept small: summits of one height stand near each other on a ridge (Liberty Cap and Point Success, 2 km, 5 m).
     */
    const val SAME_HEIGHT_SUMMIT_M = 300.0

    /** T624: the heights of one summit differ by no more between copies and zooms (0 in 99 of 100; 1 for the rounding). */
    const val SAME_HEIGHT_M = 1.0

    /** T624: whether [a] and [b], read at two zooms, are one summit, their names apart. */
    internal fun sameSummit(a: io.github.jasondorjeshort.dystopo.dem.Peak, b: io.github.jasondorjeshort.dystopo.dem.Peak): Boolean {
        if (kotlin.math.abs(a.lat - b.lat) > SAME_HEIGHT_SUMMIT_M / 110_000) return false // most pairs, without the distance's sines
        val m = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(a.lat, a.lon, b.lat, b.lon)
        val ha = a.eleM
        val hb = b.eleM
        return m < SAME_SUMMIT_M || m < SAME_HEIGHT_SUMMIT_M && ha != null && hb != null && kotlin.math.abs(ha - hb) <= SAME_HEIGHT_M
    }

    /**
     * T624: whether [p], one of the peaks [at] a coarser zoom gave, is one of the first [finer] of [found], those the finer zooms
     * gave: the same name within [SAME_PEAK_M], or the same summit under another name ([sameSummit]), unless the coarser zoom
     * names that one too: a copy that names two summits close together means both. A zoom's own peaks are not held against each other.
     */
    private fun listed(found: List<io.github.jasondorjeshort.dystopo.dem.Peak>, finer: Int, at: List<io.github.jasondorjeshort.dystopo.dem.Peak>, p: io.github.jasondorjeshort.dystopo.dem.Peak): Boolean {
        fun named(a: io.github.jasondorjeshort.dystopo.dem.Peak, b: io.github.jasondorjeshort.dystopo.dem.Peak) =
            a.name == b.name && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(a.lat, a.lon, b.lat, b.lon) < SAME_PEAK_M
        return (0 until finer).any { i -> found[i].let { f -> named(f, p) || sameSummit(f, p) && at.none { named(f, it) } } }
    }

    /** T425: the zooms the last offline read found cache tiles at, coarser than its bands (`GET /horizon` `peaks.cacheZooms`). */
    @Volatile var cacheZooms: List<Int> = emptyList()
        private set

    /**
     * T419: the named towns and cities ([TownRim.CLASSES]) of the `place` layer within [rangeM] of [lat], [lon] (at [zoom],
     * else the peak read's default), from the same sources in the same order as the peaks ([PeakTiles] on the `place` layer:
     * a source whose tile has none is stepped past). Never online: the towns follow the peaks' read and its kept tiles.
     * Any thread but the UI one. T430: the map viewed earlier is a member online too (the resolver's `NAMES`, less the network).
     */
    fun readTownsAt(lat: Double, lon: Double, rangeM: Double, zoom: Int?): List<Town> = try {
        val cache = if (resolve(io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.NAMES).cache) cachedVector() else null // T425, T430
        withMaps { maps ->
            val tiles = PeakTiles(if (cache == null) maps else withCache(maps, cache), TownRim.CLASSES, TownRim.LAYER)
            if (zoom == null) TownRim.read(tiles, lat, lon, rangeM) else TownRim.read(tiles, lat, lon, rangeM, zoom)
        }
    } catch (e: Exception) {
        android.util.Log.w("Dystopo", "horizon towns failed", e)
        emptyList()
    }

    /**
     * T326: [found] tested on [terrain] and [profile] (the Panorama's farthest skyline, as devtool `panorama` tests them),
     * as the Peaks section and the names read them: the candidates closest first and ranked. [h] is the horizon they belong to.
     * T352: [maps] the maps that gave them.
     */
    fun peaksOn(h: Gnss.HorizonState, terrain: io.github.jasondorjeshort.dystopo.dem.Terrain, profile: io.github.jasondorjeshort.dystopo.dem.HorizonProfile, found: List<io.github.jasondorjeshort.dystopo.dem.Peak>, tiles: Int, t0: Long = SystemClock.elapsedRealtime(), maps: List<String> = emptyList(), kinds: List<String> = emptyList(), areaTiles: Int = 0, towns: List<Town> = emptyList()): Peaks {
        if (tiles == 0) return Peaks(h, emptyList(), emptyList(), emptyList(), 0, HorizonText.PEAKS_NO_MAP, SystemClock.elapsedRealtime() - t0)
        val all = Viewshed.peaks(terrain, profile, found)
        val labels = PeakRim.labels(all, aloft = h.aloft) // T408: from the air the highest in sight is the dominant name
        val candidates = labels.map { it.ref as PeakView }
        // T419: the towns tested on the same terrain and profile, those in sight ranked for their names.
        val townViews = TownRim.views(terrain, profile, towns)
        val townCandidates = TownRim.candidates(townViews)
        return Peaks(
            h, all, candidates, HorizonLabels.rank(labels), tiles, if (candidates.isEmpty()) HorizonText.PEAKS_NONE else null, SystemClock.elapsedRealtime() - t0, maps, kinds, areaTiles,
            townsTested = townViews, towns = townCandidates, townsRanked = TownRim.rank(townCandidates),
        )
    }

    /** The sun's day at a point: [marks] the hour dots in the phone's zone. */
    class SunDay(val key: String, val sun: HorizonSun, val marks: List<SunSample>, val ms: Long)

    @Volatile private var sunDay: SunDay? = null

    /**
     * The sun's day at [lat], [lon] for [date] (null: today at the point, [Sun.dayAt]) over [h]'s profile (the flat
     * horizon without one). A few milliseconds; kept until the horizon, the point (100 m) or the day changes.
     */
    fun sunFor(h: Gnss.HorizonState?, lat: Double, lon: Double, date: LocalDate?, now: Long = System.currentTimeMillis()): SunDay {
        val profile = h?.profile
        val (y, m, d) = date?.let { Triple(it.year, it.monthValue, it.dayOfMonth) } ?: Sun.dayAt(lat, lon, now).let { Triple(it.year, it.month, it.day) }
        val zone = TimeZone.getDefault()
        val key = listOf(profile?.let { System.identityHashCode(it) } ?: "flat:${Math.round(lat * 1000)},${Math.round(lon * 1000)}", y, m, d, zone.id).joinToString("/")
        sunDay?.takeIf { it.key == key }?.let { return it }
        val t0 = SystemClock.elapsedRealtime()
        val fn = profile?.let { p -> { az: Double -> p.angleAt(az) } }
        val sLat = profile?.lat ?: lat
        val sLon = profile?.lon ?: lon
        val sun = SunPath.of(sLat, sLon, y, m, d, fn)
        val marks = SunPath.hourMarks(sun, sLat, sLon, zone.getOffset(sun.terrain.flat.noonMs).toLong(), fn)
        return SunDay(key, sun, marks, SystemClock.elapsedRealtime() - t0).also { sunDay = it }
    }

    // ---- T317: a chosen point ----

    /** A long-press within this of a named feature (metres, or a fingertip at the map's zoom when wider) is on it: T197's 100 m. */
    const val FEATURE_PRESS_M = io.github.jasondorjeshort.dystopo.readout.KnownHeights.NEAR_FIX_M

    /**
     * The named feature (a peak, a saddle, a pass: the active pack's `mountain_peak` features of
     * [Viewshed.KNOWN_HEIGHT_CLASSES], at z13 then z12 as T197 reads them) nearest to [lat], [lon] within [radiusM], or null
     * (none, or no offline map). Off the main thread: a few tiles read.
     */
    fun featureAt(lat: Double, lon: Double, radiusM: Double): io.github.jasondorjeshort.dystopo.dem.Peak? = try {
        withMaps { maps -> // T352: the peak read's order and step, under the lease
            val tiles = PeakTiles(maps, Viewshed.KNOWN_HEIGHT_CLASSES)
            io.github.jasondorjeshort.dystopo.readout.KnownHeights.READ_ZOOMS
                .flatMap { z -> Viewshed.readPeaks(tiles, lat, lon, radiusM, zoom = z, classes = Viewshed.KNOWN_HEIGHT_CLASSES) }
                .map { it to io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, it.lat, it.lon) }
                .filter { it.second <= radiusM }.minByOrNull { it.second }?.first
        }
    } catch (e: Exception) {
        android.util.Log.w("Dystopo", "horizon feature lookup failed", e)
        null
    }

    /**
     * The view's point for a press at [lat], [lon]: on the named feature (its own place and name) when within [radiusM], else the
     * press. T396 (T397's follow-up): the feature's tagged height as [io.github.jasondorjeshort.dystopo.horizon.HorizonPoint.tagM],
     * so the summit rule ([io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.summitRule]) may stand the view on it.
     */
    fun pointFor(lat: Double, lon: Double, radiusM: Double): io.github.jasondorjeshort.dystopo.horizon.HorizonPoint =
        featureAt(lat, lon, radiusM)?.let { io.github.jasondorjeshort.dystopo.horizon.HorizonPoint(it.lat, it.lon, it.name, it.eleM) }
            ?: io.github.jasondorjeshort.dystopo.horizon.HorizonPoint(lat, lon)

    // ---- T312: Flights ----

    /** The poller's owner name while the Horizon view asks for flights. */
    const val FLIGHTS_OWNER = "horizon"

    /**
     * The query's radius (nautical miles) for a sky range: Overhead 15 (45° up at 12 km of altitude is 12 km out), Near 30
     * (its 50 km and a margin), All 100 (185 km: a cruising aircraft there stands about 1° above a flat horizon, near what
     * an eye picks out; the feed allows 250).
     */
    fun radiusNm(range: SkyRange): Int = when (range) {
        SkyRange.OVERHEAD -> 15
        SkyRange.NEAR -> 30
        SkyRange.ALL -> 100
    }

    /**
     * The Flights layer now: [list] the poller's aircraft on the plot ([HorizonFlights.of]; closest first). T531 (ADR 0085's
     * specification section 1): the eye is the resolved view location's always ([ViewLocationHolder.resolve] with the fix
     * [fix], looking down [down], the ground [h]'s profile stands on), never the phone's fix: with no ground held, sea level
     * plus eye height (the place line says the height is unknown). The profile still tests the hiding. [state] and [message] the feed's, [total] the aircraft the poller holds,
     * [onGround] and [unplaced] those left out (on the ground; no altitude), [credit] the line the view carries.
     */
    class Flights(
        val list: List<SkyFlight>, val state: FeedState, val message: String?, val total: Int, val onGround: Int, val unplaced: Int,
        val range: SkyRange, val credit: String, val atMs: Long, val owners: Set<String>,
        /** T499: the view looks down: [list] holds the aircraft below the level, Overhead mirrored (`HorizonFlights.of`). */
        val down: Boolean = false,
        /** T531: the eye [list] is placed from, for the picked flight's card (`HorizonFlights.seenFrom`). */
        val eye: HorizonFlights.Eye? = null,
    )

    fun flightsFor(h: Gnss.HorizonState?, fix: android.location.Location?, range: SkyRange, now: Long = System.currentTimeMillis(), down: Boolean = false): Flights {
        val v = AircraftPoller.view.value
        val profile = h?.profile
        val eye = eyeOf(ViewLocationHolder.resolve(fix, down, profile?.groundM))
        val list = HorizonFlights.of(v.aircraft, eye, profile, range, now, down, h?.terrain?.takeIf { down || h.aloft }) // T499: below the level, tested on the sweep's terrain; T532: from the air also in the views that do not turn over
        return Flights(
            list, v.state, v.message, v.aircraft.size, v.aircraft.count { HorizonFlights.onGround(it) }, HorizonFlights.unplaced(v.aircraft),
            range, AircraftPoller.credit, v.atMs, v.owners, down, eye,
        )
    }

    /** T531: the sky layers' eye at the view location [vf] (its place and [io.github.jasondorjeshort.dystopo.horizon.ViewFix.eyeM]), or null without one. */
    fun eyeOf(vf: io.github.jasondorjeshort.dystopo.horizon.ViewFix?): HorizonFlights.Eye? = vf?.let { HorizonFlights.Eye(it.lat, it.lon, it.eyeM) }

    /** The row's altitude in the user's units, with the flight level (T311's formatter). */
    fun altitudeText(f: SkyFlight, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): String =
        AircraftText.altitudeLine(f.aircraft.altitudeM, f.aircraft.altitudeKind, null, units, f.aircraft.report.altBaroFt)

    fun flightsJson(f: Flights?, drawn: Collection<String>?): Map<String, Any?>? = f?.let {
        linkedMapOf(
            "state" to it.state.json, "message" to it.message, "range" to it.range.key, "credit" to it.credit, "owners" to it.owners.toList(),
            "held" to it.total, "listed" to it.list.size, "onGround" to it.onGround, "noAltitude" to it.unplaced,
            "hollow" to it.list.count { s -> s.hollow }, "named" to drawn?.size,
            "aircraft" to it.list.map { s ->
                linkedMapOf(
                    "hex" to s.hex, "label" to s.label, "kind" to s.aircraft.report.kind.json, "emergency" to s.aircraft.report.emergency?.json,
                    "bearingDeg" to r1(s.bearingDeg), "elevationDeg" to r2(s.elevationDeg), "distanceM" to Math.round(s.distanceM),
                    "altitudeM" to s.aircraft.altitudeM?.let { a -> Math.round(a) }, "altitudeKind" to s.aircraft.altitudeKind.json,
                    "horizonDeg" to s.horizonDeg?.let(::r2), "hidden" to s.hidden, "stale" to s.stale, "hollow" to s.hollow,
                    "ageS" to r1(s.aircraft.ageS), "tailPoints" to s.tail.size, "tailS" to r1(s.tailS),
                    "named" to drawn?.let { d -> s.hex in d },
                )
            },
        )
    }

    // ---- JSON ----

    private fun r1(v: Double) = Math.round(v * 10) / 10.0
    private fun r2(v: Double) = Math.round(v * 100) / 100.0
    private fun iso(ms: Long?): String? = ms?.let { java.time.Instant.ofEpochMilli(it).toString() }

    /** T309: [named] the keys of the peaks the plot last named ([HorizonUi.names]); null when it has not drawn them. */
    fun peaksJson(p: Peaks?, named: Set<String>?): Map<String, Any?>? = p?.let {
        val rank = it.ranked.withIndex().associate { (i, s) -> s.label.ref to i + 1 }
        linkedMapOf(
            "reason" to it.reason, "ms" to it.ms, "tilesRead" to it.tiles, "tested" to it.all.size, "visible" to it.all.count { v -> v.visible },
            "skyline" to it.all.count { v -> v.skyline }, "candidates" to it.candidates.size, "outOfSight" to it.candidates.count { v -> !PeakRim.inSight(v) },
            "hiddenM" to PeakRim.HIDDEN_M, "named" to named?.size, "maps" to it.maps,
            "sources" to it.maps.mapIndexed { i, m -> linkedMapOf("name" to m, "kind" to it.kinds.getOrNull(i)) }, "areaTilesRead" to it.areaTiles, // T378
            "online" to it.online?.json(), // T403
            "cacheZooms" to cacheZooms, // T425: the coarser zooms the last offline read found cached tiles at
            "peaks" to it.candidates.map { v ->
                val s = it.scoreOf(v)
                linkedMapOf(
                    "name" to v.peak.name, "eleM" to Math.round(v.eleM), "distanceM" to Math.round(v.distanceM), "bearingDeg" to r1(v.bearingDeg),
                    "compass" to v.compass, "angleDeg" to r2(v.angleDeg), "clearanceDeg" to r2(v.clearanceDeg), "inSight" to PeakRim.inSight(v),
                    "skyline" to v.skyline, "dominant" to (s?.label?.dominant == true), "promM" to s?.label?.promM?.let { m -> Math.round(m) },
                    "score" to s?.let { x -> r2(x.score) }, "rank" to rank[v], "named" to named?.let { n -> HorizonUi.keyOf(v) in n },
                )
            },
        )
    }

    /** T419: a town's key in [townsJson]' `named` and the views' `townsDrawn`: its name and bearing to a tenth of a degree. */
    fun townKey(t: TownView): String = "${t.town.name}@${Math.round(t.view.bearingDeg * 10)}"

    /**
     * T419: the towns and cities of [p] (`GET /horizon`, `GET /panorama` `towns`): `tested` (read within the range and tested
     * for sight), `candidates` (in sight or just out of sight, as peaks), `maxNamed` ([TownRim.MAX_NAMED]), `named` (how many the view last named; null before
     * it drew) and each candidate closest first: `name`, `kind`, `capital`, `rank`, `distanceM`, `bearingDeg`, `angleDeg`,
     * `clearanceDeg`, `inSight`, `score`, `order` (its place in the ranking) and `named`; `hidden`, those tested and not in sight (`name`,
     * `kind`, `distanceM`, `clearanceDeg`: by how much).
     */
    fun townsJson(p: Peaks?, named: Set<String>?): Map<String, Any?>? = p?.let {
        val score = it.townsRanked.withIndex().associate { (i, s) -> (s.label.ref as TownView) to (i + 1 to s.score) }
        linkedMapOf(
            "tested" to it.townsTested.size, "candidates" to it.towns.size, "maxNamed" to TownRim.MAX_NAMED, "named" to named?.size,
            "towns" to it.towns.map { t ->
                linkedMapOf(
                    "name" to t.town.name, "kind" to t.town.kind, "capital" to t.town.capital, "rank" to t.town.rank,
                    "distanceM" to Math.round(t.view.distanceM), "bearingDeg" to r1(t.view.bearingDeg), "angleDeg" to r2(t.view.angleDeg),
                    "clearanceDeg" to r2(t.view.clearanceDeg), "inSight" to t.inSight, "score" to score[t]?.second?.let(::r2), "order" to score[t]?.first,
                    "named" to named?.let { n -> townKey(t) in n },
                )
            },
            "hidden" to it.townsTested.filter { t -> !t.candidate }.map { t ->
                linkedMapOf("name" to t.town.name, "kind" to t.town.kind, "distanceM" to Math.round(t.view.distanceM), "clearanceDeg" to r2(t.view.clearanceDeg))
            },
        )
    }

    fun sunJson(s: SunDay): Map<String, Any?> {
        val t = s.sun.terrain
        val clock = { ms: Long? -> ms?.let { ClockFormat.text(it) } }
        return linkedMapOf(
            "date" to "%04d-%02d-%02d".format(s.sun.year, s.sun.month, s.sun.day), "onTerrain" to s.sun.onTerrain, "ms" to s.ms,
            "terrainSunriseMs" to t.sunriseMs, "terrainSunsetMs" to t.sunsetMs, "terrainSunriseUtc" to iso(t.sunriseMs), "terrainSunsetUtc" to iso(t.sunsetMs),
            "terrainSunrise" to clock(t.sunriseMs), "terrainSunset" to clock(t.sunsetMs),
            "flatSunriseMs" to t.flat.sunriseMs, "flatSunsetMs" to t.flat.sunsetMs, "flatSunrise" to clock(t.flat.sunriseMs), "flatSunset" to clock(t.flat.sunsetMs),
            "noonMs" to t.flat.noonMs, "sunMinutes" to Math.round(t.sunMinutes), "alwaysUp" to t.alwaysUp,
            "sunlit" to t.sunlit.map { listOf(it.startMs, it.endMs) },
            "gaps" to t.gaps.map { g -> linkedMapOf("fromMs" to g.span.startMs, "toMs" to g.span.endMs, "bearingDeg" to r1(g.bearingDeg), "horizonDeg" to r2(g.horizonDeg)) },
            "pathSamples" to s.sun.path.size, "pathClear" to s.sun.path.count { it.clear }, "stepMin" to SunPath.STEP_MS / 60_000,
            "highestDeg" to s.sun.path.maxOfOrNull { it.altitudeDeg }?.let(::r1),
            "hourMarks" to s.marks.map { m -> linkedMapOf("at" to ClockFormat.text(m.timeMs), "azimuthDeg" to r1(m.azimuthDeg), "altitudeDeg" to r1(m.altitudeDeg), "clear" to m.clear) },
        )
    }
}
