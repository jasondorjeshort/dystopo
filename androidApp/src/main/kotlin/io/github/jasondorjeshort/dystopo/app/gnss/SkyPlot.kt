package io.github.jasondorjeshort.dystopo.app.gnss

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.gnss.Constellation
import io.github.jasondorjeshort.dystopo.gnss.Satellite
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import io.github.jasondorjeshort.dystopo.horizon.RimGeometry
import io.github.jasondorjeshort.dystopo.horizon.RimPt
import io.github.jasondorjeshort.dystopo.maplibre.NightColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * T307: the GPS view's colours. Day: the map style's paper and ink; night: the same tokens through the style's own night
 * transform ([NightColors], as `MapLibreStyle` turns the map), so the view matches the map it was opened from. The
 * horizon band is the style's terrain token (its hillshade accent, `#6b5a4d`) over the paper.
 */
class GnssPalette(val night: Boolean) {
    private fun tok(hex: Long): Color {
        if (!night) return Color(hex or 0xFF000000)
        val v = hex.toInt()
        val (r, g, b) = NightColors.of((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF)
        return Color(r, g, b)
    }

    /** The style's paper (`#f6f1e4`). */
    val paper = tok(0xf6f1e4)
    val card = tok(0xfffcf5)
    val ink = tok(0x2b2420)
    val muted = tok(0x5e4f42)
    val line = tok(0xb9a88f)
    val link = if (night) Color(0xFF8CC4EC) else Color(0xFF1F6AA5)
    val band = tok(0x6b5a4d).copy(alpha = if (night) 0.55f else 0.38f)
    val sky = tok(0xfffdf7)
}

/**
 * The C/N0 colour ramp: a perceptually even, colour-blind-safe sequential scale (dark violet through teal and green to
 * yellow; not red to green), one stop every 10 dB-Hz from [RAMP_FROM]. The legend shows it in dB-Hz and the list carries
 * the number, so colour is never the only cue.
 */
object Cn0Ramp {
    const val RAMP_FROM = 10.0
    const val RAMP_TO = 50.0
    private val STOPS = listOf(0xFF440154, 0xFF3B528B, 0xFF21918C, 0xFF5EC962, 0xFFFDE725).map { Color(it) }

    fun of(cn0: Double): Color {
        val t = ((cn0 - RAMP_FROM) / (RAMP_TO - RAMP_FROM)).coerceIn(0.0, 1.0) * (STOPS.size - 1)
        val i = t.toInt().coerceAtMost(STOPS.size - 2)
        val f = (t - i).toFloat()
        val a = STOPS[i]
        val b = STOPS[i + 1]
        return Color(a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f)
    }

    /** Text drawn on [of]'s colour: dark on the light end, white on the dark. */
    fun textOn(cn0: Double): Color = if (cn0 >= 34) Color(0xFF1A1A1A) else Color.White
}

/** The shape each system is drawn with (circle GPS, square GLONASS, triangle Galileo, pentagon BeiDou, hexagon QZSS, oval NavIC, diamond SBAS). */
enum class Mark { CIRCLE, SQUARE, TRIANGLE, PENTAGON, HEXAGON, OVAL, DIAMOND, STAR }

fun markOf(c: Constellation): Mark = when (c) {
    Constellation.GPS -> Mark.CIRCLE
    Constellation.GLONASS -> Mark.SQUARE
    Constellation.GALILEO -> Mark.TRIANGLE
    Constellation.BEIDOU -> Mark.PENTAGON
    Constellation.QZSS -> Mark.HEXAGON
    Constellation.IRNSS -> Mark.OVAL
    Constellation.SBAS -> Mark.DIAMOND
    Constellation.UNKNOWN -> Mark.STAR
}

/** The outline of [mark] centred at [c], [r] its half-size (px). */
fun markPath(mark: Mark, c: Offset, r: Float): Path = Path().apply {
    fun poly(n: Int, start: Double, scale: Float = r) {
        for (k in 0 until n) {
            val a = start + 2 * PI * k / n
            val p = Offset(c.x + scale * sin(a).toFloat(), c.y - scale * cos(a).toFloat())
            if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    when (mark) {
        Mark.CIRCLE -> addOval(androidx.compose.ui.geometry.Rect(c, r))
        Mark.SQUARE -> addRect(androidx.compose.ui.geometry.Rect(c.x - r * 0.85f, c.y - r * 0.85f, c.x + r * 0.85f, c.y + r * 0.85f))
        Mark.TRIANGLE -> poly(3, 0.0, r * 1.15f)
        Mark.PENTAGON -> poly(5, 0.0, r * 1.05f)
        Mark.HEXAGON -> poly(6, PI / 6)
        Mark.OVAL -> addOval(androidx.compose.ui.geometry.Rect(c.x - r * 1.2f, c.y - r * 0.75f, c.x + r * 1.2f, c.y + r * 0.75f))
        Mark.DIAMOND -> poly(4, 0.0, r * 1.15f)
        Mark.STAR -> {
            for (k in 0 until 10) {
                val a = 2 * PI * k / 10
                val s = if (k % 2 == 0) r * 1.15f else r * 0.5f
                val p = Offset(c.x + s * sin(a).toFloat(), c.y - s * cos(a).toFloat())
                if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
    }
}

/** One satellite as the plot draws it: its strongest signal, and whether it is heard on more than one band. */
class PlotSat(val sat: Satellite, val secondBand: Boolean)

fun plotSats(sats: List<Satellite>): List<PlotSat> = sats.groupBy { it.id }.values.map { s ->
    PlotSat(s.maxBy { it.cn0 }, s.mapNotNull { it.band }.distinct().size > 1)
}.sortedWith(compareBy<PlotSat> { it.sat.cn0 }) // the strongest drawn last, on top

/**
 * T307: the sky plot: the sky as a circle (the rim the horizon, the centre straight up, rings at 30 and 60 degrees,
 * labelled), turned by [rotationDeg] (the phone's heading in "Follow the phone", 0 north up) with N, E, S and W on the rim
 * and north always marked; the terrain's skyline ([horizon]) as a band from the rim inwards; each satellite a [markOf]
 * shape filled by [Cn0Ramp], a thick outline when used in the fix, its number beside it, a ring when heard on a second
 * band; the sun where it stands when above the horizon ([sunAltDeg], [sunAzDeg]).
 * T408: [down] turns the plot over (the Horizon view looking down from the air, `LookDown`): the centre the nadir, the
 * rings angles below the level ("−30°", "−60°"), the land the shaded area inside the skyline and the sky the ring between
 * it and the rim; whatever stands above the level sits on the rim.
 * T424: [beyondDeg] puts the rim past the level (`LookDown.beyondDeg`): the level a ring inside it labelled "0°", the rim
 * labelled with its own angle, the land below 0° (above it looking down) drawn out to the rim. [landPending]: looking down
 * with the land still being worked out, the disc is drawn as land, not sky (the first frame is not a white sky).
 */
@Composable
fun SkyPlot(
    sats: List<PlotSat>, horizon: HorizonProfile?, rotationDeg: Double, sunAzDeg: Double?, sunAltDeg: Double?,
    pal: GnssPalette, description: String, down: Boolean = false, modifier: Modifier = Modifier,
    beyondDeg: Double = 0.0, landPending: Boolean = false,
    /** T424: drawn in the centre over an empty disc (no land to draw: the reason is on the terrain line). */
    noLand: String? = null,
    /** T308: the Horizon view's layers (the sun's path, the peaks), drawn over the skyline and under the sun and satellites. */
    extra: (DrawScope.(PlotGeometry) -> Unit)? = null,
    /** T546: drawn on the skyline band, under the rings and their labels (the water seen on the land). */
    ground: (DrawScope.(PlotGeometry) -> Unit)? = null,
    /** T308: drawn last, over the satellites (the peaks' names, so a satellite never hides one). */
    over: (DrawScope.(PlotGeometry) -> Unit)? = null,
) {
    // T535: the line in words is read out with the plot.
    val said = SkyHearing.listedUnheard(sats.map { it.sat })?.let { "$description. ${GnssText.hearingNone(it)}" } ?: description
    Canvas(modifier.semantics { contentDescription = said }) {
        val g = PlotGeometry.of(this.size.width, this.size.height, density, rotationDeg, down, beyondDeg)
        val c = g.c
        val labelPx = g.labelPx
        val radius = g.radius
        fun at(elDeg: Double, azDeg: Double): Offset = g.at(elDeg, azDeg)
        drawCircle(pal.sky, radius, c)
        if (horizon == null && down && landPending) drawCircle(pal.band, radius, c) // T424: the land while it is worked out
        // The terrain's skyline: the band between the rim and the horizon's elevation at each bearing.
        if (horizon != null) {
            val band = Path().apply {
                // Up: the ring between the rim and the skyline. T408, down: the land inside the skyline (all of the disc
                // where the skyline stands above the level).
                if (!down) {
                    fillType = PathFillType.EvenOdd
                    addOval(androidx.compose.ui.geometry.Rect(c, radius))
                }
                for (k in 0..360) {
                    val p = at(horizon.angleAt(k.toDouble()), k.toDouble()) // T424: below the level too, out to the rim
                    if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                close()
            }
            drawPath(band, pal.band, style = Fill)
            ground?.invoke(this, g) // T546
        }
        // The rim, the level (0; T424: inside the rim when it stands past the level), 30 and 60 degrees, and the cross.
        if (beyondDeg > 0) drawCircle(pal.line, radius, c, style = Stroke(1.dp.toPx()))
        for (el in listOf(0.0) + LookDown.RINGS) drawCircle(pal.line, radius * LookDown.plotFraction(if (down) -el else el, down, beyondDeg).toFloat(), c, style = Stroke(if (el == 0.0) 1.6.dp.toPx() else 1.dp.toPx()))
        for (az in listOf(0.0, 90.0)) drawLine(pal.line, g.rimAt(az), g.rimAt(az + 180), 1.dp.toPx())
        val text = android.graphics.Paint().apply { isAntiAlias = true; textSize = 12.dp.toPx(); color = pal.muted.toArgb() }
        for (deg in listOf(0.0) + LookDown.RINGS) {
            val label = LookDown.ringLabel(deg, down) // T408: "−30°" looking down
            val p = at(if (down) -deg else deg, rotationDeg + 45)
            drawContext.canvas.nativeCanvas.drawText(label, p.x + 3.dp.toPx(), p.y - 3.dp.toPx(), text)
        }
        if (beyondDeg > 0) { // T424: the rim's own angle, at RIM_LABEL_DEG on screen
            val p = at(if (down) beyondDeg else -beyondDeg, rotationDeg + RimGeometry.RIM_LABEL_DEG)
            drawContext.canvas.nativeCanvas.drawText(LookDown.rimLabel(beyondDeg, down), p.x + 3.dp.toPx(), p.y - 3.dp.toPx(), text)
        }
        noLand?.takeIf { horizon == null }?.let { msg ->
            val centred = android.graphics.Paint(text).apply { textAlign = android.graphics.Paint.Align.CENTER; textSize = 14.dp.toPx() }
            drawContext.canvas.nativeCanvas.drawText(msg, c.x, c.y + radius * 0.5f, centred) // below the centre, clear of the ring labels
        }
        // N, E, S, W outside the rim; north bold with a mark on the rim.
        val points = android.graphics.Paint().apply { isAntiAlias = true; textSize = labelPx; color = pal.ink.toArgb(); textAlign = android.graphics.Paint.Align.CENTER }
        for ((az, label) in listOf(0.0 to "N", 90.0 to "E", 180.0 to "S", 270.0 to "W")) {
            val a = (az - rotationDeg) * PI / 180
            val r = radius + labelPx * 0.85f
            val p = Offset(c.x + r * sin(a).toFloat(), c.y - r * cos(a).toFloat())
            points.isFakeBoldText = az == 0.0
            points.color = (if (az == 0.0) pal.link else pal.ink).toArgb()
            drawContext.canvas.nativeCanvas.drawText(label, p.x, p.y + labelPx * 0.36f, points)
        }
        northMark(c, radius, rotationDeg, pal.link)
        extra?.invoke(this, g)
        sun(sunAzDeg, sunAltDeg, ::at, pal)
        // The satellites. T535: each number keeps off the ring labels, the compass letters and the north mark.
        val svid = android.graphics.Paint().apply { isAntiAlias = true; textSize = 10.5f.dp.toPx(); color = pal.ink.toArgb() }
        val rim = RimGeometry(c.x.toDouble(), c.y.toDouble(), radius.toDouble(), rotationDeg, density.toDouble(), down, beyondDeg)
        val compassPaint = android.graphics.Paint(points).apply { isFakeBoldText = true }
        val rfm = text.fontMetrics
        val cfm = compassPaint.fontMetrics
        val blocked = SatNumbers.labelBoxes(
            rim, { text.measureText(it).toDouble() }, rfm.ascent.toDouble(), rfm.descent.toDouble(),
            { compassPaint.measureText(it).toDouble() }, cfm.ascent.toDouble(), cfm.descent.toDouble(),
        )
        for (ps in sats) satelliteMark(ps, at(ps.sat.elevationDeg, ps.sat.azimuthDeg), pal, svid, blocked)
        // T535: satellites listed but none heard: the line in words, over the marks below the centre.
        SkyHearing.listedUnheard(sats.map { it.sat })?.let { n -> hearingLine(GnssText.hearingNone(n), c, radius, pal) }
        over?.invoke(this, g)
    }
}

/**
 * One satellite's mark at [p]: its system's shape 8 dp across filled by [Cn0Ramp] when heard, a thick outline when used in
 * the fix, a ring when heard on a second band, its number beside it in [svid]. T327: shared with the Panorama's lens.
 */
internal fun DrawScope.satelliteMark(ps: PlotSat, p: Offset, pal: GnssPalette, svid: android.graphics.Paint, blocked: List<RimBox> = emptyList()) {
    val s = ps.sat
    val r = 8.dp.toPx()
    val path = markPath(markOf(s.constellation), p, r)
    if (s.tracked) drawPath(path, Cn0Ramp.of(s.cn0))
    drawPath(path, pal.ink, style = Stroke(if (s.used) 3.dp.toPx() else 1.dp.toPx()))
    if (ps.secondBand) drawCircle(pal.ink, r + 4.dp.toPx(), p, style = Stroke(1.dp.toPx()))
    val label = s.svid.toString()
    val fm = svid.fontMetrics
    // T535: beside the mark, or the first other side clear of [blocked] (the plot's labels; the lens passes none).
    val box = SatNumbers.place(RimPt(p.x.toDouble(), p.y.toDouble()), r.toDouble(), svid.measureText(label).toDouble(), fm.ascent.toDouble(), fm.descent.toDouble(), density.toDouble(), blocked)
    drawContext.canvas.nativeCanvas.drawText(label, box.left.toFloat(), (box.top - fm.ascent).toFloat(), svid)
}

/**
 * T535: the plot's line when satellites are listed but none is heard ([GnssText.hearingNone]), in two lines at its colon on
 * a card-coloured plate below the centre, smaller where a line would not fit the disc there.
 */
private fun DrawScope.hearingLine(line: String, c: Offset, radius: Float, pal: GnssPalette) {
    val cut = line.indexOf(": ")
    val lines = if (cut > 0) listOf(line.substring(0, cut + 1), line.substring(cut + 2)) else listOf(line)
    val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 13.dp.toPx(); color = pal.ink.toArgb(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true }
    val room = radius * 1.5f // the chord at half the radius below the centre is 1.73 radii; a margin on each side
    val widest = lines.maxOf { paint.measureText(it) }
    if (widest > room) paint.textSize *= room / widest
    val fm = paint.fontMetrics
    val lineH = fm.descent - fm.ascent
    val w = lines.maxOf { paint.measureText(it) }
    val pad = 6.dp.toPx()
    val top = c.y + radius * 0.5f - lineH * lines.size / 2
    val plate = androidx.compose.ui.geometry.Rect(c.x - w / 2 - pad, top - pad, c.x + w / 2 + pad, top + lineH * lines.size + pad)
    drawRoundRect(pal.card.copy(alpha = 0.92f), plate.topLeft, plate.size, androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
    drawRoundRect(pal.line, plate.topLeft, plate.size, androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
    lines.forEachIndexed { i, l -> drawContext.canvas.nativeCanvas.drawText(l, c.x, top + i * lineH - fm.ascent, paint) }
}

/**
 * T535: the satellites the plot lists when the phone hears none of them: their count (one per satellite, whatever the
 * bands), or null when none is listed or any is heard (C/N0 above 0). Thirty hollow marks with no fix are positions
 * predicted from the almanac or ephemeris with nothing received (the idea of 2026-12-02: a flight's metal fuselage).
 */
object SkyHearing {
    fun listedUnheard(sats: List<Satellite>): Int? {
        if (sats.isEmpty() || sats.any { it.tracked }) return null
        return sats.map { it.id }.distinct().size
    }
}

/**
 * T535: where a satellite's number stands: beside its mark on the right as before, else on the left, below or above,
 * the first clear of [place]'s blocked boxes (the ring labels, the compass letters and the north mark, [labelBoxes]
 * through [RimGeometry] as the peak names keep off them); where every side touches one, the side touching least. Pure,
 * px; the app's unit test checks no number overlaps a label.
 */
object SatNumbers {
    /** The number's box ([width], [ascent] negative and [descent] of its text) beside a mark of half-size [markR] at [p]. */
    fun place(p: RimPt, markR: Double, width: Double, ascent: Double, descent: Double, dp: Double, blocked: List<RimBox>): RimBox {
        val gap = 3 * dp
        val besideBase = p.y - markR * 0.4
        val sides = listOf(
            RimBox(p.x + markR + gap, besideBase + ascent, p.x + markR + gap + width, besideBase + descent), // right (T307's)
            RimBox(p.x - markR - gap - width, besideBase + ascent, p.x - markR - gap, besideBase + descent), // left
            RimBox(p.x - width / 2, p.y + markR + gap, p.x + width / 2, p.y + markR + gap - ascent + descent), // below
            RimBox(p.x - width / 2, p.y - markR - gap + ascent - descent, p.x + width / 2, p.y - markR - gap), // above
        )
        if (blocked.isEmpty()) return sides[0]
        return sides.firstOrNull { b -> blocked.none { it.overlaps(b) } } ?: sides.minBy { b -> blocked.sumOf { overlap(it, b) } }
    }

    private fun overlap(a: RimBox, b: RimBox): Double =
        maxOf(0.0, minOf(a.right, b.right) - maxOf(a.left, b.left)) * maxOf(0.0, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))

    /**
     * The plot's labels as [SkyPlot] draws them on [rim]: the ring labels (0, 30 and 60 degrees, and the rim's own past the
     * level), measured by [ringWidth] with [ringAscent] and [ringDescent] (12 dp text), and the compass letters with the
     * north mark ([RimGeometry.compassBoxes], [compassWidth] at [RimGeometry.COMPASS_DP]).
     */
    fun labelBoxes(
        rim: RimGeometry, ringWidth: (String) -> Double, ringAscent: Double, ringDescent: Double,
        compassWidth: (String) -> Double, compassAscent: Double, compassDescent: Double,
    ): List<RimBox> {
        val out = ArrayList<RimBox>()
        for (el in listOf(0.0) + LookDown.RINGS) {
            out += rim.ringLabel(if (rim.down) -el else el, ringWidth(LookDown.ringLabel(el, rim.down)), ringAscent, ringDescent)
        }
        if (rim.beyondDeg > 0) {
            out += rim.ringLabel(if (rim.down) rim.beyondDeg else -rim.beyondDeg, ringWidth(LookDown.rimLabel(rim.beyondDeg, rim.down)), ringAscent, ringDescent, RimGeometry.RIM_LABEL_DEG)
        }
        return out + rim.compassBoxes(compassWidth, compassAscent, compassDescent)
    }
}

/**
 * T308: where the plot draws: its centre [c], the rim's [radius] (the square's half less room for N E S W), turned by
 * [rotationDeg]; [at] places an elevation and a true azimuth (the rim 0 degrees, the centre 90). The Horizon view's
 * layers and taps use the same numbers as [SkyPlot].
 */
class PlotGeometry(
    val c: Offset, val radius: Float, val labelPx: Float, val rotationDeg: Double, val down: Boolean = false,
    /** T424: how far past the level the rim stands (`LookDown.beyondDeg`). */
    val beyondDeg: Double = 0.0,
) {
    /** T408: [down] turns it over ([LookDown.plotFraction]): the centre the nadir, an angle below the level toward it. */
    fun at(elDeg: Double, azDeg: Double): Offset {
        val r = radius * LookDown.plotFraction(elDeg, down, beyondDeg).toFloat()
        val a = (azDeg - rotationDeg) * PI / 180
        return Offset(c.x + r * sin(a).toFloat(), c.y - r * cos(a).toFloat())
    }

    /** T424: the point on the rim at true azimuth [azDeg]. */
    fun rimAt(azDeg: Double): Offset {
        val a = (azDeg - rotationDeg) * PI / 180
        return Offset(c.x + radius * sin(a).toFloat(), c.y - radius * cos(a).toFloat())
    }

    companion object {
        /** The geometry of a plot [width] by [height] px at [density] px per dp. */
        fun of(width: Float, height: Float, density: Float, rotationDeg: Double, down: Boolean = false, beyondDeg: Double = 0.0): PlotGeometry {
            val labelPx = 15 * density
            return PlotGeometry(Offset(width / 2, height / 2), minOf(width, height) / 2 - labelPx * 1.6f, labelPx, rotationDeg, down, beyondDeg)
        }
    }
}

private fun DrawScope.northMark(c: Offset, radius: Float, rotationDeg: Double, color: Color) {
    val a = -rotationDeg * PI / 180
    val tip = Offset(c.x + (radius + 2.dp.toPx()) * sin(a).toFloat(), c.y - (radius + 2.dp.toPx()) * cos(a).toFloat())
    val back = radius - 9.dp.toPx()
    val w = 5.dp.toPx()
    val base = Offset(c.x + back * sin(a).toFloat(), c.y - back * cos(a).toFloat())
    val side = Offset(cos(a).toFloat() * w, sin(a).toFloat() * w)
    drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(base.x + side.x, base.y + side.y); lineTo(base.x - side.x, base.y - side.y); close() }, color)
}

private fun DrawScope.sun(azDeg: Double?, altDeg: Double?, at: (Double, Double) -> Offset, pal: GnssPalette) {
    if (azDeg == null || altDeg == null || altDeg < -0.5) return
    sunMark(at(altDeg.coerceAtLeast(0.0), azDeg), pal)
}

/** The sun's mark at [p]: a disc of the card's colour, ink-edged, with eight rays. T327: shared with the Panorama's lens. */
internal fun DrawScope.sunMark(p: Offset, pal: GnssPalette) {
    val r = 6.dp.toPx()
    drawCircle(pal.card, r, p)
    drawCircle(pal.ink, r, p, style = Stroke(1.5.dp.toPx()))
    for (k in 0 until 8) {
        val a = 2 * PI * k / 8
        val d = Offset(sin(a).toFloat(), -cos(a).toFloat())
        drawLine(pal.ink, Offset(p.x + d.x * (r + 2.dp.toPx()), p.y + d.y * (r + 2.dp.toPx())), Offset(p.x + d.x * (r + 5.dp.toPx()), p.y + d.y * (r + 5.dp.toPx())), 1.5.dp.toPx())
    }
}

/** A legend mark: [mark] in [fill] with an outline as the plot draws it. */
@Composable
fun MarkIcon(mark: Mark, fill: Color?, outline: Color, thick: Boolean = false, ring: Boolean = false, sunIcon: Boolean = false, band: Color? = null, size: Dp = 22.dp) {
    Box(Modifier.size(size)) {
        Canvas(Modifier.size(size)) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            if (band != null) {
                drawRect(band)
                return@Canvas
            }
            if (sunIcon) {
                sun(0.0, 90.0, { _, _ -> c }, paletteFor(outline))
                return@Canvas
            }
            val r = if (ring) 5.dp.toPx() else 7.dp.toPx()
            val path = markPath(mark, c, r)
            fill?.let { drawPath(path, it) }
            drawPath(path, outline, style = Stroke(if (thick) 3.dp.toPx() else 1.dp.toPx()))
            if (ring) drawCircle(outline, r + 4.dp.toPx(), c, style = Stroke(1.dp.toPx()))
        }
    }
}

private fun paletteFor(outline: Color): GnssPalette =
    if (outline.luminance() > 0.5f) GnssPalette(true) else GnssPalette(false)

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
