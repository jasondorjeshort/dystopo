package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import io.github.jasondorjeshort.dystopo.app.gnss.PlotGeometry
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.dem.GroundRecord
import io.github.jasondorjeshort.dystopo.horizon.GroundClass
import io.github.jasondorjeshort.dystopo.horizon.PanoramaScene
import io.github.jasondorjeshort.dystopo.horizon.SkyGround
import io.github.jasondorjeshort.dystopo.horizon.TileClasses
import io.github.jasondorjeshort.dystopo.maplibre.NightColors
import io.github.jasondorjeshort.dystopo.packs.Holdings
import kotlin.math.pow

/**
 * T546 (ADR 0087 items 4 to 9, the drawing half of the idea's pass 2): water in both sky views on the phone.
 *
 * - **Classes after the sweep** ([compute]): the record of the visible ground a sweep kept (`Horizon.sweep(record = true)`:
 *   the Panorama's view range sweep at 0.5 and 1 degree, `PanoramaData`; the Horizon view's one 1 degree sweep,
 *   `Gnss.sweep`) classed from the `water` layer of the vector tiles the names read reads, under the names purpose
 *   ([HorizonData.withClassTiles]: the open maps, the areas kept as tiles, the online names kept as an area, the map viewed
 *   earlier; never a new online read), at the names read's zoom for each distance ([TileClasses]); `landcover` decoded only
 *   under the debug switch [landCover] (`classes=all`). T546's lookup of any water since the sample before is on
 *   (`SkyGround.spans`).
 * - **Drawing** ([drawLensWater], [drawRimWater]): each span after its layer's fill and before the nearer layers' (the
 *   Panorama; the Horizon view has one band), its class's colour from the table ([tints], the map style's fills) laid over
 *   the layer's grey at its opacity and faded toward that grey with distance (the ramp: [FADE_AT_RANGE] times (distance /
 *   range) to the [RAMP_POWER]), not toward the sky. Same-class spans of one shade are joined: their quads go into one path,
 *   so neighbouring bins draw with no seam.
 * - **The switch** ([on]): the one value both views read for the layer. T548 binds it to the synced `skyWater` setting
 *   (on by default); until then it is on, and debug `POST /panorama?water=1|0` sets it.
 * - **Debug only** (the routes exist on debug builds only): `classes=all` ([landCover]) and `tint=` ([parseTint]: the
 *   table's colours, opacities and the ramp set at run time, so tuning needs no rebuild).
 * - **The cost** (ADR 0087, Deferred: over [FALLBACK_LINE_MS] for the lookups and the merge after the tile read at 100 km
 *   on the emulator, water would be held to 30 km with the reason `range`): measured by T546 at the Rainier viewpoints
 *   under the line, so the fallback is not built; [Water.afterReadMs] reports it on every run (`GET /panorama`, `GET /horizon`
 *   `water`).
 */
object SkyWater {
    /** The layer on in both views (T548: the `skyWater` setting writes it). */
    @Volatile var on: Boolean = true

    /** Debug (`classes=all`): land cover (wood, wetland, rock, glacier) is decoded and drawn too. */
    @Volatile var landCover: Boolean = false

    /** The ramp: at the view's range a span is faded this far toward its layer's grey. */
    const val FADE_AT_RANGE = 0.6

    /** The ramp's curve: the fade grows as (distance / range) to this power (1: in proportion). */
    const val RAMP_POWER = 1.0

    /** ADR 0087's line for the fallback (ms after the tile read, at 100 km on the emulator); not crossed at T546. */
    const val FALLBACK_LINE_MS = 300.0

    /** Shades a class's colour ramp is cut into for joining (quads of one class and shade share a path). */
    const val SHADES = 24

    /** The colours and the ramp in force: [table] (each class's colour and opacity), [fade] and [power] (the ramp). */
    class Tints(val table: Map<GroundClass, SkyGround.Tint>, val fade: Double, val power: Double) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "fade" to fade, "power" to power,
            "table" to table.entries.associate { (c, t) -> c.key to linkedMapOf("rgb" to "%06x".format(t.rgb), "opacity" to t.opacity) },
            "default" to (this === DEFAULT),
        )
    }

    val DEFAULT = Tints(SkyGround.TABLE, FADE_AT_RANGE, RAMP_POWER)

    @Volatile var tints: Tints = DEFAULT
        private set

    /** Compose state bumped on the main thread when water lands or a debug switch changes: both views draw again. */
    var revision by objectStateOf(0)

    /** Makes the Compose state on the main thread (`PanoramaData.prepare`). */
    fun prepare() {
        revision
    }

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Asks both views to draw again (any thread). */
    fun changed() {
        main.post { revision++ }
    }

    /**
     * `tint=`: comma-separated `key:value` pairs: a class (`ocean`, `lake`, `river`, `pond`, `wood`, `wetland`, `rock`,
     * `glacier`, or `water` for the four water classes) to `rrggbb` or `rrggbb@opacity`; `fade:<0..1>` and `power:<0.1..5>`
     * (the ramp); `reset` alone the defaults. Unnamed entries keep their values. Null when the spec does not parse.
     */
    fun parseTint(spec: String, from: Tints = tints): Tints? {
        if (spec == "reset") return DEFAULT
        val table = LinkedHashMap(from.table)
        var fade = from.fade
        var power = from.power
        for (part in spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val k = part.substringBefore(':', "").lowercase()
            val v = part.substringAfter(':', "")
            if (k.isEmpty() || v.isEmpty()) return null
            when (k) {
                "fade" -> fade = v.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return null
                "power" -> power = v.toDoubleOrNull()?.takeIf { it in 0.1..5.0 } ?: return null
                else -> {
                    val classes = if (k == "water") GroundClass.entries.filter { it.water } else listOf(GroundClass.entries.firstOrNull { it.key == k } ?: return null)
                    val rgb = v.substringBefore('@').removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16) ?: return null
                    val op = if ('@' in v) v.substringAfter('@').toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return null else null
                    for (c in classes) {
                        val old = table[c]!!
                        table[c] = SkyGround.Tint(old.styleLayer, rgb, op ?: old.opacity)
                    }
                }
            }
        }
        return Tints(table, fade, power)
    }

    /** Sets [tints] (debug `tint=`) and draws again. */
    fun setTints(t: Tints) {
        tints = t
        changed()
    }

    /**
     * The water of one sweep's record: [spans] (null when it could not be worked out), [reason] when none is drawn (`none`:
     * none in sight; `noMap`: no map here holds the tiles, every lookup found none; null with spans), the class set
     * ([landCover]), the record's step, rises and bytes, and the cost: [lookupMs] the lookups and the merge with the tiles'
     * first reads and decoding inside, [readMs] and [decodeMs] those, [afterReadMs] the rest (ADR 0087's 300 ms line), the
     * tiles read and missing, the lookups and those with no tile, the sources that answered (name and kind), the zooms read
     * to their bands' edges, and [aloft] (the Horizon view from the air: no online read, as the names).
     */
    class Water(
        val record: GroundRecord, val landCover: Boolean, val rangeM: Double, val spans: SkyGround.Spans?, val reason: String?,
        val lookupMs: Double, val readMs: Double, val decodeMs: Double, val tilesRead: Int, val tilesMissing: Int,
        val lookups: Long, val lookupsWithoutTile: Long, val sources: Map<String, String>, val bands: List<Pair<Int, Double>>,
        val aloft: Boolean, val purpose: String, val ms: Long,
    ) {
        val afterReadMs: Double get() = lookupMs - readMs - decodeMs
    }

    /**
     * The water of [record] (a sweep at [lat] to [rangeM]) from the tiles [purpose]'s names read reads, at the names read's
     * zoom ([zoom], its coarsest). Off the main thread: it reads and decodes tiles.
     */
    fun compute(record: GroundRecord, lat: Double, rangeM: Double, zoom: Int, purpose: Holdings.Purpose, aloft: Boolean): Water {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val all = landCover
        return HorizonData.withClassTiles(purpose) { tiles ->
            val tc = TileClasses(tiles, lat, rangeM, landCover = all, coarsest = zoom)
            val spans = SkyGround.spans(record, tc)
            val reason = when {
                spans.spans.isNotEmpty() -> null
                tc.lookups > 0 && tc.lookupsWithoutTile == tc.lookups -> REASON_NO_MAP
                else -> REASON_NONE
            }
            Water(
                record, all, rangeM, spans, reason, spans.lookupMs, tc.readMs, tc.decodeMs, tc.tilesRead, tc.tilesMissing,
                tc.lookups, tc.lookupsWithoutTile, LinkedHashMap(tiles.sources), tc.bands(), aloft, purpose.word,
                android.os.SystemClock.elapsedRealtime() - t0,
            )
        }
    }

    const val REASON_OFF = "off"
    const val REASON_NONE = "none"
    const val REASON_NO_MAP = "noMap"
    const val REASON_WAITING = "waiting"

    /** A span's colour: [cls]'s from [t] over [grey] at its opacity, faded toward [grey] at [distanceM] of [rangeM]. */
    fun colour(cls: GroundClass, distanceM: Double, rangeM: Double, grey: Color, night: Boolean, t: Tints = tints): Color? {
        val tint = t.table[cls] ?: return null
        val rgb = tint.rgb
        val c = if (!night) Color(0xFF000000.toInt() or rgb) else NightColors.of((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF).let { (r, g, b) -> Color(r, g, b) }
        val base = lerp(grey, c, tint.opacity.toFloat())
        return lerp(base, grey, fadeAt(distanceM, rangeM, t).toFloat())
    }

    /** The ramp at [distanceM] of [rangeM]: how far toward the grey, 0 to [Tints.fade]. */
    fun fadeAt(distanceM: Double, rangeM: Double, t: Tints = tints): Double = t.fade * (distanceM / rangeM).coerceIn(0.0, 1.0).pow(t.power)

    /** The shade a span is joined in (its fade cut into [SHADES]): neighbouring spans of one class and shade share a path. */
    private fun shade(distanceM: Double, rangeM: Double): Int = ((distanceM / rangeM).coerceIn(0.0, 1.0) * (SHADES - 1) + 0.5).toInt()

    /** Quads drawn on the last frame of each view (the routes' `drawn`). */
    @Volatile var lensDrawn = 0
    @Volatile var rimDrawn = 0

    /** `GET /panorama` and `GET /horizon` `water`. */
    fun json(w: Water?, waiting: Boolean, drawn: Int?): Map<String, Any?> {
        val s = w?.spans
        return linkedMapOf(
            "on" to on, "classes" to if (landCover) "all" else "water",
            "reason" to when {
                !on -> REASON_OFF
                w == null -> if (waiting) REASON_WAITING else null
                else -> WaterText.reason(w) // T548: noMap aloft or with the online map paused named apart (the line under the Water button)
            },
            "spans" to (s?.spans?.size ?: 0),
            "spansByClass" to s?.spans?.groupingBy { it.cls.key }?.eachCount(),
            "nearestKmByClass" to s?.spans?.groupBy { it.cls.key }?.mapValues { (_, l) -> r1(l.minOf { it.distanceM } / 1000) },
            "farthestKmByClass" to s?.spans?.groupBy { it.cls.key }?.mapValues { (_, l) -> r1(l.maxOf { it.farM } / 1000) },
            "drawn" to drawn,
            // T604: the bearings whose water runs from straight down (the place in or over water); T623: the rises above the eye read as land.
            "straightDown" to s?.spans?.filter { it.cls.water && it.lowDeg <= -90.0 }?.distinctBy { it.bin }?.size,
            "aboveEye" to s?.aboveEye,
            "rangeKm" to w?.rangeM?.let { r1(it / 1000) },
            "record" to w?.record?.let { r -> linkedMapOf("stepDeg" to r.stepDeg, "bins" to r.bins, "rises" to r.totalRises, "candidates" to r.totalCandidates, "bytes" to r.bytes) },
            "ms" to w?.let { linkedMapOf("total" to it.ms, "lookup" to r1(it.lookupMs), "read" to r1(it.readMs), "decode" to r1(it.decodeMs), "afterRead" to r1(it.afterReadMs), "lineMs" to FALLBACK_LINE_MS) },
            "along" to s?.let { linkedMapOf("lookups" to it.alongLookups, "risesMadeWater" to it.alongHits) },
            "tiles" to w?.let { linkedMapOf("read" to it.tilesRead, "missing" to it.tilesMissing, "lookups" to it.lookups, "withoutTile" to it.lookupsWithoutTile) },
            "sources" to w?.sources?.map { (n, k) -> linkedMapOf("name" to n, "kind" to k) },
            "zooms" to w?.bands?.map { (z, to) -> linkedMapOf("zoom" to z, "toKm" to r1(to / 1000)) },
            "purpose" to w?.purpose, "aloft" to w?.aloft,
            "tint" to tints.json(),
        )
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0

    // ---- drawing ----

    /**
     * The Panorama: [quads]' spans of layer [layer] (its grey [grey], the view range [rangeM]), after the layer's fill and
     * before its ridge line and the nearer layers. Returns the quads drawn.
     */
    fun DrawScope.drawLensWater(quads: PanoramaScene.GroundQuads, layer: Int, grey: Color, rangeM: Double, night: Boolean): Int {
        val t = tints
        val paths = HashMap<Int, Path>()
        val colours = HashMap<Int, Color>()
        val c = quads.corners
        var n = 0
        for (q in 0 until quads.count) {
            if (quads.layer[q] != layer) continue
            val span = quads.spans.spans[quads.span[q]]
            val k = span.cls.ordinal * SHADES + shade(span.distanceM, rangeM)
            if (k !in colours) colours[k] = colour(span.cls, span.distanceM, rangeM, grey, night, t) ?: continue
            val p = paths.getOrPut(k) { Path() }
            val o = 8 * q
            p.moveTo(c[o].toFloat(), c[o + 1].toFloat())
            p.lineTo(c[o + 2].toFloat(), c[o + 3].toFloat())
            p.lineTo(c[o + 4].toFloat(), c[o + 5].toFloat())
            p.lineTo(c[o + 6].toFloat(), c[o + 7].toFloat())
            p.close()
            n++
        }
        for ((k, p) in paths) drawPath(p, colours.getValue(k))
        return n
    }

    /**
     * The Horizon view's round plot: [spans] each as its bin's sector from its low angle to its high (on [g], looking down
     * too), over the skyline band ([grey]: the band as it shows over the sky), the range [rangeM]. Returns the quads drawn.
     */
    fun DrawScope.drawRimWater(g: PlotGeometry, spans: SkyGround.Spans, grey: Color, rangeM: Double, night: Boolean): Int {
        val t = tints
        val paths = HashMap<Int, Path>()
        val colours = HashMap<Int, Color>()
        val half = spans.stepDeg / 2
        var n = 0
        for (s in spans.spans) {
            val k = s.cls.ordinal * SHADES + shade(s.distanceM, rangeM)
            if (k !in colours) colours[k] = colour(s.cls, s.distanceM, rangeM, grey, night, t) ?: continue
            val az = s.bin * spans.stepDeg
            val p = paths.getOrPut(k) { Path() }
            fun to(o: Offset, first: Boolean) = if (first) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
            to(g.at(s.lowDeg, az - half), true)
            to(g.at(s.lowDeg, az + half), false)
            to(g.at(s.highDeg, az + half), false)
            to(g.at(s.highDeg, az - half), false)
            p.close()
            n++
        }
        for ((k, p) in paths) drawPath(p, colours.getValue(k))
        return n
    }
}
