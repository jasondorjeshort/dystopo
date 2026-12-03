package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.server.*

import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import io.github.jasondorjeshort.dystopo.dem.Composite
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.sources.elevation.BestSource
import io.github.jasondorjeshort.dystopo.sources.elevation.SwissAltiSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * T442 (ADR 0079, Out of scope: "a seam bias correction where a surface model lies under bare earth: built only if T442
 * measures a step the feather leaves at a forested edge"). Over one window, where `--top` (a bare-earth source) ends and
 * `--below` (Copernicus, a surface model) fills, it measures:
 * - the hard step: `below - top` at the top's outermost cells (what a cut with no feather would show);
 * - what the feather leaves: the composite as `best` makes it (`Composite.over`, `--feather-m`), its largest jump between
 *   neighbouring cells across the edge (`SwissAltiSource.seamSteps`), the ramp the step leaves (`rampGradePercent`, the
 *   `|below - top| * |grad s|` term of the band's slope) and the whole `|grad(composite - top)|` over the band
 *   (`bandGradePercent`, which also holds the fill's own texture), in percent;
 * - the same with a perimeter bias: the median of the hard step over the edge cells within `--bias-radius-m`, subtracted
 *   from `below` at the edge and faded out over `--bias-taper-m` beyond it (a relative of Delta Surface Fill), with the
 *   grade that fade adds outside the edge.
 * Each figure for all edge cells and split by the top's elevation (`--low-below-m`, `--high-above-m`): there is no land
 * cover in the window, so the low band stands for the forested valleys and the high one for the alpine ground, a stated
 * proxy. Writes the two composites' hillshades side by side to `--out` and prints one JSON object. Nothing in `shared` is
 * changed by it; the correction lives only here.
 */
class SeamBiasCommand : AreaCommand("seam-bias") {
    override fun help(context: Context) =
        "T442: the step where a bare-earth source meets Copernicus, with the feather alone and with a perimeter bias."

    private val top by option("--top", help = "the bare-earth source that ends in the window").default("hrdem")
    private val below by option("--below", help = "the source that fills beyond it").default("copernicus")
    private val featherM by option("--feather-m").double().default(BestSource.GLOBAL_FEATHER_METERS)
    private val radiusM by option("--bias-radius-m", help = "edge cells this close give the local bias (their median)").double().default(1000.0)
    private val taperM by option("--bias-taper-m", help = "the bias fades out over this distance beyond the edge").double().default(1000.0)
    private val lowBelow by option("--low-below-m", help = "edge cells whose top elevation is below this: the low (forested) band").double().default(1200.0)
    private val highAbove by option("--high-above-m", help = "edge cells above this: the high (alpine) band").double().default(1800.0)
    private val style by StyleOptions()
    private val out by option("--out", help = "output PNG (default out/<area>-seam-bias-z<zoom>.png)").file()

    override fun run() {
        listOf(top, below).forEach { if (it !in ElevationSource.ids) throw UsageError("unknown source '$it'") }
        val (name, box) = Areas.resolve(area, bbox)
        val window = MercatorWindow.forBbox(box, zoom)
        val timings = Timings()
        val t = timings.time("$top.fetch") { ElevationSource.byId(top).fetch(window).grid }
        val c = timings.time("$below.fetch") { ElevationSource.byId(below).fetch(window).grid }
        val r = SeamBias.measure(t, c, featherM, radiusM, taperM, lowBelow, highAbove)
        val outFile = out ?: File("out/${name ?: "bbox"}-seam-bias-z$zoom.png")
        val panels = listOf(r.plain, r.corrected).mapIndexed { i, g -> MapRenderer.render(g, zoom, style, timings, "panel$i.").image }
        outFile.absoluteFile.parentFile.mkdirs()
        ImageIO.write(sideBySide(panels, listOf("feather only", "feather + perimeter bias")), "png", outFile)
        val report = linkedMapOf<String, Any?>("area" to name, "bbox" to listOf(box.west, box.south, box.east, box.north),
            "zoom" to zoom, "cellSizeMeters" to Math.round(window.cellSizeMeters * 100) / 100.0, "top" to top, "below" to below,
            "featherM" to featherM, "biasRadiusM" to radiusM, "biasTaperM" to taperM,
            "bands" to linkedMapOf("lowBelowM" to lowBelow, "highAboveM" to highAbove),
            "topCoveragePermille" to (Composite.coverage(t) * 1000).roundToInt(),
            "belowCoveragePermille" to (Composite.coverage(c) * 1000).roundToInt(),
            "output" to outFile.path, "timingsMs" to timings.ms) + r.report
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    private fun sideBySide(panels: List<BufferedImage>, labels: List<String>): BufferedImage {
        val gap = 16
        val labelHeight = 56
        val img = BufferedImage(panels.sumOf { it.width } + gap * (panels.size - 1), panels.maxOf { it.height } + labelHeight, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, img.width, img.height)
        g.font = RenderFonts.bold(36.0)
        var x = 0
        for ((p, label) in panels.zip(labels)) {
            g.color = Color(40, 40, 40)
            g.drawString(label, x + 12, 42)
            g.drawImage(p, x, labelHeight, null)
            x += p.width + gap
        }
        g.dispose()
        return img
    }
}

object SeamBias {
    class Result(val report: Map<String, Any?>, val plain: ElevationGrid, val corrected: ElevationGrid)

    fun measure(t: ElevationGrid, c: ElevationGrid, featherM: Double, radiusM: Double, taperM: Double,
                lowBelow: Double, highAbove: Double): Result {
        val w = t.width
        val h = t.height
        val cs = t.cellSizeMeters
        val n = w * h
        val tv = t.values
        val cv = c.values
        fun ok(k: Int) = !tv[k].isNaN() && !cv[k].isNaN()
        // The top's outermost cells: covered, with a 4-neighbour inside the window that it does not cover.
        val edge = ArrayList<Int>()
        for (j in 0 until h) for (i in 0 until w) {
            val k = j * w + i
            if (!ok(k)) continue
            val out = (i > 0 && tv[k - 1].isNaN()) || (i + 1 < w && tv[k + 1].isNaN()) ||
                (j > 0 && tv[k - w].isNaN()) || (j + 1 < h && tv[k + w].isNaN())
            if (out) edge += k
        }
        val d = DoubleArray(edge.size) { (cv[edge[it]] - tv[edge[it]]).toDouble() }
        // The local bias: the median step over the edge cells within the radius (buckets of the radius's size).
        val rc = maxOf(1, (radiusM / cs).roundToInt())
        val buckets = HashMap<Long, MutableList<Int>>()
        fun bkey(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
        edge.forEachIndexed { e, k -> buckets.getOrPut(bkey(k % w / rc, k / w / rc)) { ArrayList() }.add(e) }
        val bias = DoubleArray(edge.size) { e ->
            val k = edge[e]
            val i = k % w
            val j = k / w
            val near = ArrayList<Double>()
            for (bi in i / rc - 1..i / rc + 1) for (bj in j / rc - 1..j / rc + 1) {
                for (o in buckets[bkey(bi, bj)].orEmpty()) {
                    val ko = edge[o]
                    if (hypot((ko % w - i).toDouble(), (ko / w - j).toDouble()) <= rc) near += d[o]
                }
            }
            median(near)
        }
        // Every cell's nearest edge cell (multi-source breadth-first, 8 neighbours), for the bias field.
        val nearest = IntArray(n) { -1 }
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        edge.forEachIndexed { e, k ->
            nearest[k] = e
            queue[tail++] = k
        }
        while (head < tail) {
            val k = queue[head++]
            val i = k % w
            val j = k / w
            for (dj in -1..1) for (di in -1..1) {
                val ii = i + di
                val jj = j + dj
                if (ii < 0 || jj < 0 || ii >= w || jj >= h) continue
                val kk = jj * w + ii
                if (nearest[kk] >= 0) continue
                nearest[kk] = nearest[k]
                queue[tail++] = kk
            }
        }
        val taperCells = taperM / cs
        val corr = FloatArray(n) { k ->
            val e = nearest[k]
            if (e < 0 || cv[k].isNaN()) 0f
            else if (!tv[k].isNaN()) bias[e].toFloat()
            else {
                val ke = edge[e]
                val dist = hypot((k % w - ke % w).toDouble(), (k / w - ke / w).toDouble())
                val s = (dist / taperCells).coerceIn(0.0, 1.0)
                (bias[e] * (1 - s * s * (3 - 2 * s))).toFloat()
            }
        }
        val c2 = ElevationGrid(w, h, cs, FloatArray(n) { cv[it] - corr[it] })
        val feather = featherM / cs
        val plain = Composite.over(t, c, feather)
        val corrected = Composite.over(t, c2, feather)

        val low = edge.indices.filter { tv[edge[it]] < lowBelow }
        val high = edge.indices.filter { tv[edge[it]] > highAbove }
        fun steps(idx: List<Int>, v: (Int) -> Double) = stats(idx.map(v))
        val hard = linkedMapOf<String, Any?>("all" to steps(edge.indices.toList()) { d[it] },
            "low" to steps(low) { d[it] }, "high" to steps(high) { d[it] })
        val residual = linkedMapOf<String, Any?>("all" to steps(edge.indices.toList()) { d[it] - bias[it] },
            "low" to steps(low) { d[it] - bias[it] }, "high" to steps(high) { d[it] - bias[it] })
        val biasStats = linkedMapOf<String, Any?>("all" to steps(edge.indices.toList()) { bias[it] },
            "low" to steps(low) { bias[it] }, "high" to steps(high) { bias[it] })

        // The grade the feather adds over the band: |grad(composite - top)| where the top covers, within the band.
        val inBand = BooleanArray(n)
        val edgeLow = BooleanArray(n)
        val edgeHigh = BooleanArray(n)
        for (k in 0 until n) {
            val e = nearest[k]
            if (e < 0 || !ok(k)) continue
            val ke = edge[e]
            if (hypot((k % w - ke % w).toDouble(), (k / w - ke / w).toDouble()) <= feather) {
                inBand[k] = true
                edgeLow[k] = tv[ke] < lowBelow
                edgeHigh[k] = tv[ke] > highAbove
            }
        }
        fun grades(m: ElevationGrid, sel: BooleanArray): Map<String, Any?> {
            val g = ArrayList<Double>()
            for (j in 1 until h - 1) for (i in 1 until w - 1) {
                val k = j * w + i
                if (!inBand[k] || !sel[k]) continue
                if (!inBand[k - 1] || !inBand[k + 1] || !inBand[k - w] || !inBand[k + w]) continue
                fun f(kk: Int) = (m.values[kk] - tv[kk]).toDouble()
                val gx = (f(k + 1) - f(k - 1)) / (2 * cs)
                val gy = (f(k + w) - f(k - w)) / (2 * cs)
                g += hypot(gx, gy) * 100
            }
            return stats(g)
        }
        // The feather's own term: where the band blends fill f into top t with weight s(w), grad(composite - t) =
        // (1 - s) grad(f - t) - (f - t) grad(s). The first term is the fill's texture, there outside the edge too; the
        // second is the ramp the step leaves, |f - t| * 6w(1 - w) / band, with w as Composite.over takes it.
        fun ramp(fill: FloatArray, sel: BooleanArray): Map<String, Any?> {
            val g = ArrayList<Double>()
            for (k in 0 until n) {
                if (!inBand[k] || !sel[k]) continue
                val ke = edge[nearest[k]]
                val dist = hypot((k % w - ke % w).toDouble(), (k / w - ke / w).toDouble()) + 1
                val wt = ((dist - 0.5) / feather).coerceIn(0.0, 1.0)
                g += abs(fill[k] - tv[k]) * 6 * wt * (1 - wt) / (feather * cs) * 100
            }
            return stats(g)
        }
        val all = BooleanArray(n) { true }
        // The grade the fade adds beyond the edge (bias case only): |grad(corr)| where the top does not cover.
        val fade = ArrayList<Double>()
        for (j in 1 until h - 1) for (i in 1 until w - 1) {
            val k = j * w + i
            if (!tv[k].isNaN() || cv[k].isNaN() || corr[k] == 0f) continue
            val gx = (corr[k + 1] - corr[k - 1]) / (2 * cs)
            val gy = (corr[k + w] - corr[k - w]) / (2 * cs)
            fade += hypot(gx, gy) * 100
        }
        val plainJump = SwissAltiSource.seamSteps(t, c, plain)
        val corrJump = SwissAltiSource.seamSteps(t, c2, corrected)
        val report = linkedMapOf<String, Any?>(
            "edgeCells" to edge.size, "edgeCellsLow" to low.size, "edgeCellsHigh" to high.size,
            "hardStepM" to hard, "perimeterBiasM" to biasStats, "residualStepWithBiasM" to residual,
            "featherOnly" to linkedMapOf("largestNeighbourJumpM" to plainJump?.first?.let { r2(it) },
                "rampGradePercent" to linkedMapOf("all" to ramp(cv, all), "low" to ramp(cv, edgeLow), "high" to ramp(cv, edgeHigh)),
                "bandGradePercent" to linkedMapOf("all" to grades(plain, all), "low" to grades(plain, edgeLow), "high" to grades(plain, edgeHigh))),
            "featherWithBias" to linkedMapOf("largestNeighbourJumpM" to corrJump?.first?.let { r2(it) },
                "rampGradePercent" to linkedMapOf("all" to ramp(c2.values, all), "low" to ramp(c2.values, edgeLow), "high" to ramp(c2.values, edgeHigh)),
                "bandGradePercent" to linkedMapOf("all" to grades(corrected, all), "low" to grades(corrected, edgeLow), "high" to grades(corrected, edgeHigh)),
                "fadeGradeBeyondEdgePercent" to stats(fade)),
        )
        return Result(report, plain, corrected)
    }

    private fun r2(x: Double) = Math.round(x * 100) / 100.0

    fun median(v: List<Double>): Double = if (v.isEmpty()) 0.0 else v.sorted().let { s ->
        if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    fun stats(v: List<Double>): Map<String, Any?> {
        if (v.isEmpty()) return linkedMapOf("n" to 0)
        val s = v.sorted()
        fun p(q: Double) = r2(s[((s.size - 1) * q).roundToInt()])
        val absS = v.map { abs(it) }.sorted()
        return linkedMapOf("n" to s.size, "mean" to r2(s.average()), "p10" to p(0.1), "median" to p(0.5), "p90" to p(0.9),
            "absP90" to r2(absS[((absS.size - 1) * 0.9).roundToInt()]), "absMax" to r2(absS.last()))
    }
}
