package io.github.jasondorjeshort.dystopo.app

import android.location.Location
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.cos

/**
 * The "you are here" marker: our own GeoJSON source plus three circle layers on top of the style
 * (accuracy halo in ground metres, white ring, blue dot). It replaces MapLibre's LocationComponent,
 * whose puck is built from symbol layers and did not draw on the emulator (its layers were present,
 * on top and visible, the source moved, yet no icon appeared). Circle layers need no sprites or
 * animators, and they show in map snapshots. Main thread only.
 *
 * T203, three looks ([Mode]): the GPS dot; the terrain estimate (the survey of 2026-11-01: a hollow dot, white inside the
 * existing blue outline, so it is never taken for a fix, and a dashed ring at the estimate's spread in ground metres in
 * place of the accuracy disc, its own line source and layer since a circle layer draws no dashes); and no position
 * after the give-up (a grey dot on the last estimate, no ring). The puck has no heading cone, so none is shown or hidden.
 *
 * T251, two more: a fix the recorder kept but flagged as poor (over the activity's accuracy bound, or a network fix)
 * draws in the estimate's look ([Mode.FLAGGED]: hollow dot, dashed ring at its accuracy), and a puck whose fix is older
 * than the activity's gap rule turns grey in place ([Mode.STALE], the no-position look) rather than staying blue. The
 * long-press card's first line names whichever look is under the finger ([PuckText]).
 *
 * T409: under Flying the puck stands at the fix moved up to now (`MapController.positionNow`) and the fix itself is drawn
 * faint behind it ([show]'s `behind`): a small pale blue dot with a thin white edge at 45 % opacity, joined to the puck by
 * a thin pale line, below the halo, so the two read as one mark and its trail, not as two positions. Empty otherwise.
 */
class LocationPuck {
    enum class Mode(val code: String) {
        GPS("gps"), ESTIMATE("estimate"), LOST("lost"),
        /** T251: a recorded fix flagged as poor, drawn as the estimate is. */
        FLAGGED("flagged"),
        /** T251: no fix for longer than the activity's gap rule, drawn as the give-up is. */
        STALE("stale");

        /** T251: drawn hollow with a dashed ring at the accuracy. */
        val hollow: Boolean get() = this == ESTIMATE || this == FLAGGED
        /** T251: drawn grey, no ring: no position now. */
        val grey: Boolean get() = this == LOST || this == STALE
    }

    private var source: GeoJsonSource? = null
    private var accuracy: CircleLayer? = null
    private var ringSource: GeoJsonSource? = null
    private var dot: CircleLayer? = null
    private var style: org.maplibre.android.maps.Style? = null
    private var ringLayer: LineLayer? = null
    private var whiteRing: CircleLayer? = null
    private var fixSource: GeoJsonSource? = null
    private var fixLine: LineLayer? = null
    private var fixDot: CircleLayer? = null

    /** T409: where the puck stands now (the moved position under Flying), or null before the first [show]. */
    var shownAt: Location? = null
        private set

    /** T251: times the puck's layers were moved back on top of layers added after them (the track's head covered the grey puck). */
    var raised = 0L
        private set

    /** T203: the look shown now. */
    var mode = Mode.GPS
        private set

    /** Adds the source and layers to a freshly loaded style, showing [last] if there is one. */
    fun install(style: org.maplibre.android.maps.Style, last: Location?) {
        // T409: the fix behind a moved puck, faint, first so the halo and the puck draw over it.
        val fs = GeoJsonSource(FIX_SOURCE)
        style.addSource(fs)
        val fl = LineLayer(FIX_LINE, FIX_SOURCE).withProperties(
            PropertyFactory.lineColor("#1a66d9"),
            PropertyFactory.lineWidth(1.5f),
            PropertyFactory.lineOpacity(0.45f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
        style.addLayer(fl)
        val fd = CircleLayer(FIX_DOT, FIX_SOURCE).withProperties(
            PropertyFactory.circleRadius(5f),
            PropertyFactory.circleColor("#1a66d9"),
            PropertyFactory.circleOpacity(0.45f),
            PropertyFactory.circleStrokeColor("#ffffff"),
            PropertyFactory.circleStrokeWidth(1f),
            PropertyFactory.circleStrokeOpacity(0.45f),
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
        style.addLayer(fd)
        fixSource = fs
        fixLine = fl
        fixDot = fd
        val src = GeoJsonSource(SOURCE)
        style.addSource(src)
        val acc = CircleLayer(ACCURACY, SOURCE).withProperties(
            PropertyFactory.circleColor("#2f7be5"),
            PropertyFactory.circleOpacity(0.18f),
            PropertyFactory.circleStrokeColor("#2f7be5"),
            PropertyFactory.circleStrokeOpacity(0.5f),
            PropertyFactory.circleStrokeWidth(1f),
            PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
        )
        style.addLayer(acc)
        // T203: the estimate's dashed ring (empty unless estimating).
        val ring = GeoJsonSource(ESTIMATE_SOURCE)
        style.addSource(ring)
        val rl = LineLayer(ESTIMATE_RING, ESTIMATE_SOURCE).withProperties(
            PropertyFactory.lineColor("#1a66d9"),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineOpacity(0.85f),
            PropertyFactory.lineDasharray(arrayOf(2f, 2f)),
        )
        style.addLayer(rl)
        val wr = CircleLayer(RING, SOURCE).withProperties(
            PropertyFactory.circleRadius(11f),
            PropertyFactory.circleColor("#ffffff"),
            PropertyFactory.circleStrokeColor("rgba(0,0,0,0.35)"),
            PropertyFactory.circleStrokeWidth(1.5f),
        )
        style.addLayer(wr)
        val d = CircleLayer(DOT, SOURCE).withProperties(
            PropertyFactory.circleRadius(7.5f),
            PropertyFactory.circleColor("#1a66d9"),
        )
        style.addLayer(d)
        source = src
        accuracy = acc
        ringSource = ring
        dot = d
        this.style = style
        ringLayer = rl
        whiteRing = wr
        val m = mode
        mode = Mode.GPS
        val behind = lastBehind
        (shownAt ?: last)?.let { show(it, m, behind) }
    }

    fun uninstall() {
        style = null
        ringLayer = null
        whiteRing = null
        source = null
        accuracy = null
        ringSource = null
        dot = null
        fixSource = null
        fixLine = null
        fixDot = null
    }

    /** T409: the fix drawn behind the puck at the last [show], or null. */
    private var lastBehind: Location? = null

    val installed: Boolean get() = source != null

    /**
     * Shows the puck at [loc] in [look]. T409: [behind] is the fix itself when [loc] is that fix moved up to now (Flying),
     * drawn faint with a line to the puck; null clears it.
     */
    fun show(loc: Location, look: Mode = Mode.GPS, behind: Location? = null) {
        if (look != mode) raise() // T251: on a change of look, back on top (the track's head mark drew over the grey puck)
        shownAt = loc
        lastBehind = behind
        source?.setGeoJson(Point.fromLngLat(loc.longitude, loc.latitude))
        fixSource?.setGeoJson(
            if (behind == null) org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList<org.maplibre.geojson.Feature>())
            else org.maplibre.geojson.FeatureCollection.fromFeatures(listOf(
                org.maplibre.geojson.Feature.fromGeometry(LineString.fromLngLats(listOf(
                    Point.fromLngLat(behind.longitude, behind.latitude), Point.fromLngLat(loc.longitude, loc.latitude),
                ))),
                org.maplibre.geojson.Feature.fromGeometry(Point.fromLngLat(behind.longitude, behind.latitude)),
            )),
        )
        setMode(look)
        // T203: the estimate's ring at its spread; nothing for the other looks.
        ringSource?.setGeoJson(
            if (look.hollow) org.maplibre.geojson.FeatureCollection.fromFeature(org.maplibre.geojson.Feature.fromGeometry(ring(loc.latitude, loc.longitude, loc.accuracy.toDouble())))
            else org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList<org.maplibre.geojson.Feature>()),
        )
        // MapLibre's world is 512 px wide at zoom 0, so one pixel there spans 78271.517 m * cos(lat).
        val r0 = loc.accuracy / (78271.517 * cos(Math.toRadians(loc.latitude)))
        accuracy?.setProperties(
            PropertyFactory.circleRadius(
                Expression.interpolate(
                    Expression.exponential(2), Expression.zoom(),
                    Expression.stop(0, r0), Expression.stop(24, r0 * (1 shl 24)),
                ),
            ),
        )
    }

    /**
     * T251: moves the puck's layers back above any added after them (the track overlay's start, head and end marks are
     * installed later and drew over it, hiding the grey look), so the marker is always the top mark. Only when it is not.
     * T539: the Flights layer asks for it too once its layers are on the style (near a busy airport the planes hid the dot);
     * [on] is that style, and a puck still on another one is left alone: its own install on the new style puts it on top.
     */
    fun raise(on: org.maplibre.android.maps.Style? = style) {
        val st = style ?: return
        if (st !== on) return
        val layers = listOfNotNull(fixLine, fixDot, accuracy, ringLayer, whiteRing, dot)
        if (layers.size != 6) return
        runCatching {
            if (st.layers.lastOrNull()?.id == DOT) return
            for (l in layers) st.removeLayer(l)
            for (l in layers) st.addLayer(l)
            raised++
        }
    }

    /** T203: the look's paint, set only when it changes. */
    private fun setMode(m: Mode) {
        if (m == mode) return
        mode = m
        accuracy?.setProperties(
            PropertyFactory.circleOpacity(if (m == Mode.GPS) 0.18f else 0f),
            PropertyFactory.circleStrokeOpacity(if (m == Mode.GPS) 0.5f else 0f),
        )
        dot?.setProperties(
            *when (m) {
                Mode.GPS -> arrayOf(PropertyFactory.circleRadius(7.5f), PropertyFactory.circleColor("#1a66d9"), PropertyFactory.circleStrokeWidth(0f))
                Mode.ESTIMATE, Mode.FLAGGED -> arrayOf(
                    PropertyFactory.circleRadius(6f), PropertyFactory.circleColor("#ffffff"),
                    PropertyFactory.circleStrokeColor("#1a66d9"), PropertyFactory.circleStrokeWidth(2.5f),
                )
                Mode.LOST, Mode.STALE -> arrayOf(PropertyFactory.circleRadius(7.5f), PropertyFactory.circleColor("#8f959e"), PropertyFactory.circleStrokeWidth(0f))
            },
        )
    }

    companion object {
        const val SOURCE = "dystopo-location"
        const val ACCURACY = "dystopo-location-accuracy"
        const val RING = "dystopo-location-ring"
        const val DOT = "dystopo-location-dot"
        /** T203: the estimate's dashed ring and its source. */
        const val ESTIMATE_SOURCE = "dystopo-location-estimate"
        const val ESTIMATE_RING = "dystopo-location-estimate-ring"
        /** T409: the faint fix behind a moved puck (Flying): its source, the line to the puck and its dot. */
        const val FIX_SOURCE = "dystopo-location-fix"
        const val FIX_LINE = "dystopo-location-fix-line"
        const val FIX_DOT = "dystopo-location-fix-dot"
        val LAYERS = listOf(FIX_LINE, FIX_DOT, ACCURACY, ESTIMATE_RING, RING, DOT)

        /** T203: a ring of [radiusM] ground metres around a point, as a closed line of 64 segments. */
        fun ring(lat: Double, lon: Double, radiusM: Double): LineString {
            val dLat = radiusM / 111_195.0
            val dLon = radiusM / (111_195.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
            return LineString.fromLngLats((0..64).map { i ->
                val a = 2 * Math.PI * i / 64
                Point.fromLngLat(lon + dLon * Math.sin(a), lat + dLat * Math.cos(a))
            })
        }
    }
}

/**
 * T251: the long-press card's first line when the press is on the puck, naming the mark (ADR 0031: the strings are in the
 * task report). Pure, `PuckTextTest`.
 */
object PuckText {
    fun line(mode: LocationPuck.Mode, accuracyM: Double?, ageMs: Long, network: Boolean, units: io.github.jasondorjeshort.dystopo.render.ContourUnits): String {
        val acc = accuracyM?.takeIf { it > 0 && it.isFinite() }?.let { "±" + io.github.jasondorjeshort.dystopo.render.UnitFormat.elevation(it, units) }
        return when (mode) {
            LocationPuck.Mode.GPS -> "Your position (GPS" + (acc?.let { ", $it" } ?: "") + ")"
            LocationPuck.Mode.FLAGGED ->
                "Your position, roughly (" + (if (network) "network location" else "a poor GPS fix") + (acc?.let { ", $it" } ?: "") + ")"
            LocationPuck.Mode.ESTIMATE -> io.github.jasondorjeshort.dystopo.app.tracking.TerrainText.estimating(accuracyM ?: 0.0, units)
            LocationPuck.Mode.LOST, LocationPuck.Mode.STALE -> io.github.jasondorjeshort.dystopo.app.tracking.TerrainText.lost(ageMs)
        }
    }
}

/**
 * T251: which fixes move the puck and how it draws them, as pure rules (`PuckRuleTest` replays a recording through them;
 * [MapController] and `tracking/Tracking` apply them).
 */
object PuckRule {
    /** The recorder drives the puck while a recording takes fixes: recording, not paused, not auto-paused. */
    fun recorderDrives(recording: Boolean, paused: Boolean, autoPaused: Boolean): Boolean = recording && !paused && !autoPaused

    /**
     * Whether a fix moves the puck: one of the map's own listener ([fromRecorder] false, not an estimate) only while the
     * recorder does not drive it; a [poor] one (the map's: over the bound; the recorder's: flagged) not while the terrain
     * estimate [holdsPuck] (T203). An estimate always does (it has its own one-second rule).
     */
    fun takes(fromRecorder: Boolean, estimate: Boolean, recorderDrives: Boolean, holdsPuck: Boolean, poor: Boolean): Boolean = when {
        estimate -> true
        !fromRecorder && recorderDrives -> false
        else -> !(holdsPuck && poor)
    }

    /** The look of a fix: the estimate's own, the flagged one (hollow) for a recorded fix flagged as poor, else the GPS dot. */
    fun look(estimate: Boolean, flags: Int): LocationPuck.Mode = when {
        estimate -> LocationPuck.Mode.ESTIMATE
        flags and (io.github.jasondorjeshort.dystopo.model.TrackPoint.INACCURATE or io.github.jasondorjeshort.dystopo.model.TrackPoint.NETWORK) != 0 -> LocationPuck.Mode.FLAGGED
        else -> LocationPuck.Mode.GPS
    }

    /** The age past which the puck greys: [profile]'s gap rule, else its activity's default one. */
    fun staleAfterMs(profile: io.github.jasondorjeshort.dystopo.model.ActivityProfile): Long =
        profile.gap.timeMs ?: io.github.jasondorjeshort.dystopo.model.ActivityProfile.of(profile.activity).gap.timeMs ?: DEFAULT_STALE_MS

    /** The walking activities' gap rule, for when no profile can be read. */
    const val DEFAULT_STALE_MS = 5 * 60_000L
}
