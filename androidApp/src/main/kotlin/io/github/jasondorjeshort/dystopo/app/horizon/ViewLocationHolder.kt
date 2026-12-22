package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.horizon.FixIn
import io.github.jasondorjeshort.dystopo.horizon.Height
import io.github.jasondorjeshort.dystopo.horizon.HorizonPlace
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.PlaceLine
import io.github.jasondorjeshort.dystopo.horizon.ViewFix
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationPlaceLine
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationResolver
import io.github.jasondorjeshort.dystopo.horizon.ViewEvent
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationRule
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import io.github.jasondorjeshort.dystopo.horizon.ViewVia

/**
 * T510: the one holder of where the sky views look from (the owner, 2026-12-13): a [ViewLocationSource] as Compose state, `Here`
 * (the default: the views and the map's mark follow the fix) or `At` a fixed place. `HorizonUi.point` reads it (its readers
 * in the Horizon view, the Panorama and the List unchanged). Written only through [set] and [release], main thread.
 *
 * The lifetime is `ViewLocationRule.after`'s: the place outlives the view (the switch's "Map" and system Back keep it, so the map
 * marks it, `ViewLocationOverlay`, and the switch with nothing selected reopens there); "Back to here" (in a view or on the
 * mark's card) and an opening at the fix let it go. Held in memory only: a process death or restart returns to the fix.
 * Never let go by itself (no timer, no distance; the owner's choice).
 *
 * Later sources feed this holder as further `ViewLocationSource` cases, not as new holders: hop history (a stack of `At`), a typed
 * position, a flight, a route scrub (the ideas of 2026-11-20 and 2026-12-01).
 *
 * T531 (ADR 0085 stage 1): the holder also keeps the [height] set (the debug route alone in stage 1: no control users see)
 * and the ground last read at the place ([noteGround]); [resolve] turns them, with the fix and the activity, into the one
 * [ViewFix] every sky view and its layers stand at (`ViewLocationResolver`, pure); [centre] is the flights' poll centre and
 * [line] the place line ("At <name>" or "Near <name>" or coordinates, the height, "Flights as of <time> UTC<offset>").
 * T533 (stage 2): the height control in the Horizon view and the Panorama sets it by [choose] ([flightLevel] a typed `FL<nnn>`).
 */
object ViewLocationHolder {
    /** Where the views look from. */
    var source by objectStateOf<ViewLocationSource>(ViewLocationSource.Here)
        private set

    /** The chosen point (null: the fix), as `HorizonUi.point` reads it. */
    val point: HorizonPoint? get() = ViewLocationRule.point(source)

    /**
     * The search marker's count of shown results when the place was last set ([io.github.jasondorjeshort.dystopo.app.search.SearchMarker.shows]):
     * a result shown after it is newer than the kept place and wins the switch (`HorizonPlace.switchFrom`'s `searchNewer`).
     */
    @Volatile var keptAtSearch = 0L
        private set

    /** What last changed the place (`set:<via>`, `release:<why>`), and how often, for `GET /horizon` `marker`. */
    @Volatile var lastChange: String? = null
        private set
    @Volatile var changes = 0L
        private set

    /**
     * Stands the views at [p], chosen [via] one of the ways in: stored as `Here` when it lies within `HorizonPlace.HERE_M` of
     * the fix with no height of its own (`ViewLocationRule.chosen`). T533: the kept place reopened by the switch
     * ([ViewVia.KEPT]) keeps the height it was left at. Main thread.
     */
    fun set(p: HorizonPoint, via: ViewVia) {
        val fix = Gnss.position()
        val same = via == ViewVia.KEPT && p == point // T533
        val from = point
        source = ViewLocationRule.chosen(p, via, fix?.latitude, fix?.longitude)
        if (SkyOpening.elsewhere(from, point)) HorizonUi.openedAgain() // T534: the last place's land never stands in at this one
        if (!same || source !is ViewLocationSource.At) {
            height = null // T531: a new place starts at its source's default height
            flightLevel = null // T533
        }
        keptAtSearch = io.github.jasondorjeshort.dystopo.app.search.SearchMarker.shows
        changed("set:${via.key}")
    }

    /** The views back at the fix ("Back to here", an opening at the fix, debug `open=0`). Main thread. */
    fun release(event: ViewEvent) {
        val next = ViewLocationRule.after(source, event)
        if (next == source) return
        val from = point
        source = next
        if (SkyOpening.elsewhere(from, point)) HorizonUi.openedAgain() // T534: nor the chosen place's at the phone's position
        height = null
        flightLevel = null // T533
        changed("release:${event.name.lowercase()}")
    }

    /** The chosen point's altitude changed in place (debug `altM=`), its way in kept. Main thread. */
    fun setAltitude(altM: Double?) {
        val s = source as? ViewLocationSource.At ?: return
        source = s.copy(point = s.point.copy(altM = altM))
        height = null // T531: the altitude is the point's default height (AboveSea)
        flightLevel = null // T533
        changed("altitude")
    }

    // ---- T531: the height, the ground, the resolved view location ----

    /** The height set (`POST /viewlocation?height=`), or null for the source's default (`ViewLocationResolver.defaultHeight`). */
    var height by objectStateOf<Height?>(null)
        private set

    /**
     * Stands the views at [h] ([At] keeps its place; a height set at `Here` makes it an `At` at the fix, ADR 0085 rule 4).
     * [altM] the altitude it resolves to with the ground known (null: on the ground), carried on the point as the sweep reads
     * it (`HorizonUi.altitudeFor`). T533: [level] the flight level it was typed as. Main thread.
     */
    fun setHeight(h: Height?, altM: Double?, level: Int? = null) {
        val s = source
        val at = s as? ViewLocationSource.At ?: Gnss.position()?.let { f -> ViewLocationSource.At(HorizonPoint(f.latitude, f.longitude), ViewVia.DEBUG) } ?: return
        source = at.copy(point = at.point.copy(altM = altM))
        height = h
        flightLevel = level
        changed("height:${h?.key ?: "default"}")
    }

    // T533: the height control (ADR 0085 stage 2)

    /** The number of the flight level the height was typed as (`FL350`: 350; its line says "About"), else null. */
    var flightLevel by objectStateOf<Int?>(null)
        private set

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val choices = java.util.concurrent.atomic.AtomicInteger()

    /**
     * The altitude (metres above sea level) [h] resolves to at [lat], [lon], as [setHeight] takes it: null on the ground, and
     * for an above-ground height with no ground known (it waits: [noteGround] settles it). The ground is the held elevation
     * (no download), else the one a sweep noted. Off the main thread.
     */
    fun altitudeOf(h: Height, lat: Double, lon: Double): Double? = when (h) {
        Height.Ground, Height.FromSource -> null
        is Height.AboveSea -> h.m
        is Height.AboveGround -> (io.github.jasondorjeshort.dystopo.app.trips.Trips.elevationAt(lat, lon) ?: groundAt(lat, lon))
            ?.let { g -> noteGround(lat, lon, g); g + above(h) }
    }

    /** How far above the ground [h] stands: at least eye height. */
    private fun above(h: Height.AboveGround): Double = maxOf(h.m, io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M)

    /**
     * The height control's choice at the chosen point: [h] ([level] when typed as a flight level), its ground read off the main
     * thread, then set; a later choice or a place changed meanwhile wins. Main thread; nothing at `Here` (no control there).
     */
    fun choose(h: Height, level: Int? = null) {
        val p = point ?: return
        val n = choices.incrementAndGet()
        Thread({
            val altM = altitudeOf(h, p.lat, p.lon)
            main.post { if (n == choices.get() && point?.let { it.lat == p.lat && it.lon == p.lon } == true) setHeight(h, altM, level) }
        }, "dystopo-view-height").start()
    }

    /** An above-ground height that waited for its ground stands at it now that [g] was read at [lat], [lon] (a sweep's, posted: it is noted while composing). */
    private fun settle(lat: Double, lon: Double, g: Double) {
        fun waiting(): Height.AboveGround? = (height as? Height.AboveGround)?.takeIf {
            val p = point
            p != null && p.altM == null && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, p.lat, p.lon) <= GROUND_NEAR_M
        }
        if (waiting() != null) main.post { waiting()?.let { setHeight(it, g + above(it)) } }
    }
    // end T533

    /** The ground last read at a place (lat, lon, metres): a sweep's (the Horizon view notes it) or the debug route's read. */
    private val ground = NotedGround { main.post(it) } // T534: a composition that read it is drawn again when it changes

    /** Notes the ground [groundM] read at [lat], [lon] (null or NaN: nothing kept). Any thread. */
    fun noteGround(lat: Double, lon: Double, groundM: Double?) {
        if (groundM == null || groundM.isNaN()) return
        ground.note(lat, lon, groundM)
        settle(lat, lon, groundM) // T533
    }

    /** The ground kept within [GROUND_NEAR_M] of [lat], [lon], or null. */
    fun groundAt(lat: Double, lon: Double): Double? = ground.at(lat, lon, GROUND_NEAR_M)

    /** A ground read this close to the place (metres) is its ground (a sweep's centre at the place, or the summit rule's top). */
    const val GROUND_NEAR_M = 100.0

    /** The fix as the resolver reads it (its altitude above sea level, `Gnss.altitudeM`). */
    fun fixIn(fix: android.location.Location?): FixIn? = fix?.let { FixIn(it.latitude, it.longitude, Gnss.altitudeM(it)) }

    /**
     * The view location now ([ViewLocationResolver.resolve]): the source and [height], the fix [fix], looking down [down] and
     * the activity, and the ground [groundM] at the place when the caller holds one (a profile's), else the kept [groundAt].
     */
    fun resolve(fix: android.location.Location? = Gnss.position(), down: Boolean = HorizonUi.lookingDown(), groundM: Double? = null): ViewFix? {
        val s = source
        val at = (s as? ViewLocationSource.At)?.point
        // T533: a height above the ground stands on the ground it was set from, so every view and layer has one altitude (ADR 0077).
        val set = (height as? Height.AboveGround)?.let { h -> at?.altM?.minus(above(h)) }
        // T534: at a chosen point its own ground or none, never the ground at the phone.
        val g = set ?: groundM ?: ground.under(at?.let { it.lat to it.lon }, fix?.let { it.latitude to it.longitude }, GROUND_NEAR_M)
        return ViewLocationResolver.resolve(s, height, fixIn(fix), down, HorizonUi.flying(), g)
    }

    /** The flights' poll centre (lat, lon): the resolved view location's place (the fix at `Here`, the place at `At`), or null without one. */
    fun centre(fix: android.location.Location?): Pair<Double, Double>? = when (val s = source) {
        ViewLocationSource.Here -> fix?.let { it.latitude to it.longitude }
        is ViewLocationSource.At -> s.point.lat to s.point.lon
    }

    /**
     * The names already held offline near the views' place, for "Near <name>" (no new read): the Horizon view's last peaks
     * and towns, and the Panorama's places' (`PanoramaData.kept`).
     */
    fun held(): List<ViewLocationPlaceLine.Named> {
        val out = ArrayList<ViewLocationPlaceLine.Named>()
        HorizonData.peaks?.let { p ->
            p.all.forEach { out += ViewLocationPlaceLine.Named(it.peak.name, it.peak.lat, it.peak.lon) }
            p.townsTested.forEach { out += ViewLocationPlaceLine.Named(it.town.name, it.town.lat, it.town.lon) }
        }
        runCatching {
            io.github.jasondorjeshort.dystopo.app.panorama.PanoramaData.kept.forEach { pl ->
                pl.found?.forEach { out += ViewLocationPlaceLine.Named(it.name, it.lat, it.lon) }
                pl.foundTowns.forEach { out += ViewLocationPlaceLine.Named(it.name, it.lat, it.lon) }
            }
        }
        return out
    }

    /**
     * The place line of a sky view with the fix [fix] in [units] ([note] the fix's own, T429), [flightsOn] whether its Flights
     * layer draws, [radiusNm] its poll's radius: at the fix [HorizonPlace.line]'s, unchanged; at a chosen point
     * [ViewLocationPlaceLine.line] (the place, the height when not the ground, "Flights as of" the answered poll at the centre,
     * the phone's clock and UTC offset). T532: [landM] how far the Panorama's or the List's land is drawn while its far part
     * is still being read (`PanoramaData.landShortM`), said at the fix too. [groundM] a profile's ground at the place when the caller holds one.
     */
    fun line(fix: android.location.Location?, units: io.github.jasondorjeshort.dystopo.render.ContourUnits, note: String?, flightsOn: Boolean, radiusNm: Int, groundM: Double? = null, landM: Double? = null): PlaceLine {
        val p = point
        val held = if (p != null && p.name == null) held() else emptyList()
        val base = HorizonPlace.line(p, fix?.latitude, fix?.longitude, units, note, held)
            .let { b -> if (p != null || landM == null) b else b.copy(text = b.text + ViewLocationPlaceLine.SEP + ViewLocationPlaceLine.landTo(landM, units)) } // T532: at the fix aloft too
        if (p == null) return base
        val vf = resolve(fix, groundM = groundM) ?: return base
        // T533: a chosen point within 50 m of the fix reads "Your location"; in the air there it still says the height.
        if (!base.moved) return if (vf.altM == null) base else base.copy(text = base.text + ViewLocationPlaceLine.SEP + ViewLocationPlaceLine.height(vf, units, flightLevel != null))
        val asOf = if (flightsOn) io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.answeredAtMs(vf.lat, vf.lon, radiusNm) else null
        val offset = java.util.TimeZone.getDefault().getOffset(asOf ?: System.currentTimeMillis()).toLong()
        return ViewLocationPlaceLine.line(vf, p, held, units, asOf, offset, io.github.jasondorjeshort.dystopo.app.ClockFormat.style(), landM, about = flightLevel != null).copy(distanceM = base.distanceM)
    }

    /** `GET /viewlocation` (ADR 0085 rule 9): the source, the height, the resolved fix, the layers off, the flights' centre and the mark. */
    fun json(): Map<String, Any?> {
        val fix = Gnss.position()
        val down = HorizonUi.lookingDown()
        val vf = resolve(fix, down)
        val s = source
        val radius = HorizonData.radiusNm(io.github.jasondorjeshort.dystopo.app.AppSettings.skyRange)
        val centre = centre(fix)
        val answeredAt = centre?.let { io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.answeredAtMs(it.first, it.second, radius) }
        val units = io.github.jasondorjeshort.dystopo.app.AppSettings.units
        return linkedMapOf(
            "source" to linkedMapOf("kind" to s.key, "via" to (s as? ViewLocationSource.At)?.via?.key, "name" to (s as? ViewLocationSource.At)?.point?.name),
            "height" to linkedMapOf(
                "mode" to (vf?.height ?: height)?.key, "set" to (height != null), "valueM" to when (val h = vf?.height ?: height) {
                    is Height.AboveGround -> h.m
                    is Height.AboveSea -> h.m
                    else -> null
                },
                "inEffectM" to vf?.inEffectM?.let { Math.round(it * 10) / 10.0 }, "clamped" to vf?.clamped, "waits" to vf?.waits,
                "entry" to vf?.height?.let { io.github.jasondorjeshort.dystopo.horizon.HeightEntry.of(it)?.key }, "flightLevel" to flightLevel, // T533
                "line" to vf?.let { HorizonText.heightLine(it, flightLevel, units) },
            ),
            "fix" to vf?.let { f ->
                linkedMapOf(
                    "lat" to f.lat, "lon" to f.lon, "altM" to f.altM, "groundM" to f.groundM, "eyeM" to Math.round(f.eyeM * 10) / 10.0,
                    "aloft" to f.aloft, "atFix" to f.atFix, "summitRule" to (f.summit != null), "heightUnknown" to f.heightUnknown, "asOfMs" to f.asOfMs,
                )
            },
            "layersOff" to ViewLocationResolver.layersOff(vf, down).mapKeys { it.key.key },
            "flights" to linkedMapOf(
                "centre" to centre?.let { linkedMapOf("lat" to it.first, "lon" to it.second, "radiusNm" to radius) },
                "answered" to (answeredAt != null), "answeredAtMs" to answeredAt,
                "owners" to io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.owners().toList(),
            ),
            "placeLine" to line(fix, units, io.github.jasondorjeshort.dystopo.app.Position.note(), io.github.jasondorjeshort.dystopo.app.AppSettings.AIRCRAFT.value, radius).text,
            "marker" to ViewLocationRule.mark(s, fix?.latitude, fix?.longitude)?.let { linkedMapOf("lat" to it.lat, "lon" to it.lon, "atFix" to it.atFix) },
            "lastChange" to lastChange, "changes" to changes,
        )
    }

    private fun changed(why: String) {
        lastChange = why
        changes++
        ViewLocationOverlay.refresh()
    }

    /** Makes the Compose state on the main thread (with `HorizonUi.prepare`). */
    fun prepare() {
        source; height; flightLevel // T533: the height and its level too
    }
}

/**
 * T534: the ground last read at a place, readable from any thread at once and Compose state to its readers. The sky views note
 * it while they compose, so the count its readers observe ([revision]) is raised by [later] (the main thread, after the
 * composition), and only when the ground changed: the height control composes apart from the view and skips the view's own
 * redraws, so without it the line under its field kept the ground it was first drawn with (none, just opened).
 */
internal class NotedGround(private val later: (() -> Unit) -> Unit) {
    @Volatile private var last: Triple<Double, Double, Double>? = null
    private val revision = io.github.jasondorjeshort.dystopo.app.objectIntStateOf(0)

    /** Keeps [groundM] (metres) as the ground at [lat], [lon]. Any thread. */
    fun note(lat: Double, lon: Double, groundM: Double) {
        val now = Triple(lat, lon, groundM)
        if (now == last) return
        last = now
        later { revision.intValue++ }
    }

    /** The ground kept within [nearM] metres of [lat], [lon], or null; a composition reading it follows its changes. */
    fun at(lat: Double, lon: Double, nearM: Double): Double? {
        revision.intValue
        return last?.takeIf { (gl, go) -> io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(gl, go, lat, lon) <= nearM }?.third
    }

    /** The ground under the view: at the [chosen] point when there is one (null while none is read there), else at the [fix]. */
    fun under(chosen: Pair<Double, Double>?, fix: Pair<Double, Double>?, nearM: Double): Double? =
        (chosen ?: fix)?.let { (lat, lon) -> at(lat, lon, nearM) }
}
