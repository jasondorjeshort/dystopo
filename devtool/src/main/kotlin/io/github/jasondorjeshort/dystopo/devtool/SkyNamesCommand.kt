package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.server.*
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.SummitRule
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.gpx.TrackStats

import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.LayeredSkyline
import io.github.jasondorjeshort.dystopo.horizon.LensView
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.NameLevel
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import io.github.jasondorjeshort.dystopo.horizon.PanoramaScene
import io.github.jasondorjeshort.dystopo.horizon.PanoramaText
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import io.github.jasondorjeshort.dystopo.horizon.RimGeometry
import io.github.jasondorjeshort.dystopo.horizon.RimPt
import io.github.jasondorjeshort.dystopo.horizon.SkyNames
import io.github.jasondorjeshort.dystopo.png.TerrariumPngDecoder
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.readout.KnownHeights
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong


/**
 * T514: the sky views' peak names under view changes (the survey's replay of 2026-12-07 promoted): from `--from`, the
 * Panorama's names by the stable rule ([SkyNames]) at each level and by today's per-frame placing ([HorizonLabels.place],
 * "today"), through a pan (1 degree steps round the circle at 60 and 30 degrees), a micro-pan (0.2 degree steps), a zoom
 * (100 to 10 degrees and back at every 30 degrees of bearing), a jitter (ten positions about 5 m and 100 m apart round the point, the state
 * carried as the phone carries it at the fix), a tilt and a roll sweep, a finer sweep step landing after a coarse one, and
 * the round plot (North up, and its Phone orientation turned round the circle). JSON counts (flips, moves, zoom-in
 * losses, overlaps, names per frame per level, nesting) and a PNG strip of frames.
 */
class SkyNamesCommand : CliktCommand(name = "sky-names") {
    override fun help(context: Context) =
        "The sky views' peak names under a pan, a micro-pan, a zoom, a jitter, a tilt and a roll, and the round plot turned (the stable rule at each " +
            "level against today's per-frame placing): flips, moves, zoom-in losses, overlaps and names per frame (JSON) and a strip of frames (PNG)."

    private val area by option("--area", help = "Named area: its centre is the default point and out/<area>-outdoors.pmtiles the default pack")
    private val from by option("--from", help = "lat,lon of the observer (default: the area's centre)")
    private val pack by option("--pack", help = "Outdoors vector pack for the peaks (default out/<area>-outdoors.pmtiles when it exists)").file(mustExist = true, canBeDir = false)
    private val peaksOnline by option("--peaks-online", help = "Read the peaks from the public online map's tiles (cached) instead of a pack").flag()
    private val dem by option("--dem", help = "DEM pack (Terrarium PMTiles) instead of --source").file(mustExist = true, canBeDir = false)
    private val source by option("--source", help = "Elevation source (when no --dem is given)").choice(*ElevationSource.ids.toTypedArray()).default("best")
    private val rangeKm by option("--range-km", help = "The view range, km (the app's default 30)").double().default(Viewshed.DEFAULT_RANGE_KM.toDouble())
    private val summitRule by option("--summit-rule", help = "on: stand on the summit's top (the nearest named peak within 300 m and its tag), as a chosen point does").choice("on", "off").default("off")
    private val width by option("--width", help = "Plot width, px").int().default(1080)
    private val height by option("--height", help = "Plot height, px (default three quarters of the width)").int()
    private val dp by option("--dp", help = "px per dp").double().default(2.625)
    private val rimDp by option("--rim-dp", help = "The round plot's square side, dp").double().default(LensView.REF_PLOT_DP)
    private val noJitter by option("--no-jitter", help = "Leave out the jitter (twenty sweeps)").flag()
    private val expect by option("--expect", help = "Names to look for at Normal, comma separated (their widest field of view is reported)")
    private val out by option("--out", help = "Output PNG strip (default out/<area>-sky-names.png)").file()

    private class Frame(val shown: Map<String, Pair<Double, Double>>, val onView: Set<String>, val boxes: List<RimBox>, val marks: List<RimBox>)

    override fun run() {
        val box = area?.let { Areas.resolve(it, null).second }
        val (lat0, lon0) = from?.let { s ->
            val p = s.split(",").map { it.trim().toDoubleOrNull() }
            if (p.size != 2 || p.any { it == null }) throw UsageError("--from must be lat,lon (got $s)")
            p[0]!! to p[1]!!
        } ?: box?.let { (it.south + it.north) / 2 to (it.west + it.east) / 2 } ?: throw UsageError("--from or --area is required")
        val rangeM = rangeKm * 1000
        val w = width.toDouble()
        val h = (height ?: (width * 3 / 4)).toDouble()
        val timings = Timings()
        val packFile = if (peaksOnline) null else pack ?: area?.let { File("out/$it-outdoors.pmtiles").takeIf { f -> f.isFile } }
        val reader = packFile?.let { PmtilesReader.open(FileRangeSource(it), Gzip.decompressors) }
        val live = if (peaksOnline) LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv()) else null
        val tile: ((Int, Int, Int) -> ByteArray?)? = when {
            live != null -> { z, x, y -> live.openFreeMap(z, x, y).bytes.takeIf { it.isNotEmpty() } }
            reader != null -> { z, x, y -> synchronized(reader) { reader.tile(z, x, y) } }
            else -> null
        }
        // The summit rule: the nearest named feature within 300 m, its tag and name (the phone's press finds it so).
        val feature: Peak? = if (summitRule == "on" && tile != null) {
            Viewshed.readPeaks(tile, lat0, lon0, 300.0, zoom = KnownHeights.READ_ZOOMS.first(), classes = Viewshed.KNOWN_HEIGHT_CLASSES)
                .minByOrNull { TrackStats.distanceM(lat0, lon0, it.lat, it.lon) }
        } else null
        val lat = feature?.lat ?: lat0
        val lon = feature?.lon ?: lon0
        val rule = if (summitRule == "on") SummitRule(feature?.eleM, feature?.name) else null

        val demFile = dem
        val read: (MercatorWindow) -> ElevationGrid = if (demFile != null) {
            val r = PmtilesReader.open(FileRangeSource(demFile), Gzip.decompressors)
            val hd = r.header
            val pyramid = DemPyramid(hd.minZoom, hd.maxZoom, TerrariumPngDecoder(ZlibInflate.decompressor, imageIoDecoder), cacheTiles = 512) { z, x, y -> synchronized(r) { r.tile(z, x, y) } }
            ({ win -> pyramid.window(win.zoom, win.x0, win.y0, win.width, win.height) })
        } else {
            val src = ElevationSource.byId(source)
            ({ win -> src.fetch(win).grid })
        }
        // Read wide enough for the jitter's positions (up to 900 m off).
        val terrain: Terrain = timings.time("fetch") { Viewshed.terrain(Viewshed.plan(lat, lon, minOf(rangeM + 1500, 100_000.0)), read) }
        val found: List<Peak> = timings.time("peaks.read") {
            if (tile == null) emptyList() else {
                val z = if (reader != null) minOf(Viewshed.peakZoom(lat, rangeM), reader.header.maxZoom) else Viewshed.peakZoom(lat, rangeM)
                Viewshed.readPeaks(tile, lat, lon, rangeM, z)
            }
        }
        val ranges = LayeredSkyline.ranges(rangeM)
        fun sky(la: Double, lo: Double, step: Double) = LayeredSkyline.sweep(terrain, la, lo, ranges, step, Viewshed.EYE_HEIGHT_M, rule)
        val coarse = timings.time("sweep.coarse") { sky(lat, lon, 1.0) }
        val fine = timings.time("sweep.fine") { sky(lat, lon, 0.25) }

        val img = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        val g0 = img.createGraphics()
        val text = PanoramaRender.text(g0.getFontMetrics(RenderFonts.regular(PanoramaRender.NAME_DP * dp)))
        val ringText = g0.getFontMetrics(RenderFonts.regular(12 * dp))
        g0.dispose()
        val lensSpace = SkyNames.Space.Lens.of(w)
        fun ranked(s: LayeredSkyline, prev: SkyNames.State?) = SkyNames.rank(PeakRim.labels(Viewshed.peaks(terrain, s.outer, found), prev = prev), prev)

        // The stable rule at each level: a coarse sweep first, then the fine one with the coarse layout's state (the phone's order).
        class Level(val level: NameLevel, val coarse: SkyNames.Layout, val fine: SkyNames.Layout, val ranked: List<HorizonLabels.Scored>)
        val levels = NameLevel.entries.map { lv ->
            val c = SkyNames.layout(ranked(coarse, null), lensSpace, text, dp, lv)
            val r = ranked(fine, c.state)
            Level(lv, c, SkyNames.layout(r, lensSpace, text, dp, lv, c.state), r)
        }
        val normal = levels.first { it.level == NameLevel.NORMAL }
        val todayRanked = HorizonLabels.rank(PeakRim.labels(Viewshed.peaks(terrain, fine.outer, found)))
        val corner = PanoramaScene.zoomCorner(w, h, dp)

        fun frameOf(placed: List<Pair<HorizonLabels.Placed, RimPt>>, lens: LensView, ranked: List<HorizonLabels.Scored>): Frame = Frame(
            placed.associate { (p, m) -> p.label.key to ((p.x - m.x) to (p.y - m.y)) },
            ranked.filter { lens.mark(it.label.angleDeg, it.label.bearingDeg) != null }.map { it.label.key }.toSet(),
            placed.map { it.first.box }, placed.map { it.first.mark },
        )
        fun stable(l: SkyNames.Layout, ranked: List<HorizonLabels.Scored>, aim: PanoramaAim): Frame {
            val lens = aim.lens(w, h, dp)
            return frameOf(l.onLens(lens).map { (n, m) -> n.at(m, dp) to m }, lens, ranked)
        }
        fun today(aim: PanoramaAim, s: LayeredSkyline = fine, ranked: List<HorizonLabels.Scored> = todayRanked): Frame {
            val sc = PanoramaScene.build(aim, w, h, dp, s, ranked, text, text, listOf(corner))
            return frameOf(sc.names.map { it.placed to RimPt(it.markX, it.markY) }, sc.lens, ranked)
        }
        val moveTol = 2 * dp
        fun churn(frames: List<Frame>): Pair<Int, Int> {
            var flips = 0
            var moves = 0
            for ((a, b) in frames.zipWithNext()) for (k in a.onView intersect b.onView) {
                val x = a.shown[k]
                val y = b.shown[k]
                if ((x == null) != (y == null)) flips++
                else if (x != null && y != null && hypot(x.first - y.first, x.second - y.second) > moveTol) moves++
            }
            return flips to moves
        }
        fun overlaps(f: Frame): Int {
            var n = 0
            for (i in f.boxes.indices) for (j in i + 1 until f.boxes.size) if (f.boxes[i].overlaps(f.boxes[j])) n++
            for (i in f.boxes.indices) for (j in f.marks.indices) if (i != j && f.boxes[i].overlaps(f.marks[j])) n++
            return n
        }
        fun aimAt(b: Double, fov: Double) = PanoramaAim(b, PanoramaAim.opening(w, h, b, fov).tiltDeg, fov)
        fun r2(d: Double) = (d * 100).roundToLong() / 100.0
        fun fovOf(k: Double): Double? = if (k <= 0) PanoramaAim.MAX_FOV_DEG else (2 * atan(w / 2 / (k * 180 / PI)) * 180 / PI).takeIf { it >= PanoramaAim.MIN_FOV_DEG - 1e-6 }?.let { r2(minOf(it, PanoramaAim.MAX_FOV_DEG)) }

        // The pan, the micro-pan.
        val report = linkedMapOf<String, Any?>("command" to "sky-names", "area" to area, "from" to listOf(lat, lon), "summitRule" to (rule != null), "summit" to feature?.name,
            "rangeKm" to rangeKm, "peaksRead" to found.size, "candidates" to normal.ranked.size, "plot" to listOf(w, h, dp))
        val pan = linkedMapOf<String, Any?>()
        val perFrame = linkedMapOf<String, Any?>()
        val overlapsUnrolled = linkedMapOf<String, Int>()
        val overlapExamples = ArrayList<String>()
        var nestingViolations = 0
        timings.time("pan") {
            for (fov in listOf(60.0, 30.0)) {
                val aims = (0 until 360).map { aimAt(it.toDouble(), fov) }
                val t = aims.map { today(it) }
                val byLevel = levels.associate { lv -> lv.level to aims.map { stable(lv.fine, lv.ranked, it) } }
                val (tf, tm) = churn(t)
                val row = linkedMapOf<String, Any?>("today" to linkedMapOf("flips" to tf, "moves" to tm))
                val names = linkedMapOf<String, Any?>("today" to r2(t.map { it.shown.size }.average()))
                for ((lv, fr) in byLevel) {
                    val (f, m) = churn(fr)
                    row[lv.key] = linkedMapOf("flips" to f, "moves" to m)
                    names[lv.key] = r2(fr.map { it.shown.size }.average())
                    overlapsUnrolled[lv.key] = (overlapsUnrolled[lv.key] ?: 0) + fr.sumOf(::overlaps)
                    for ((ai, f) in fr.withIndex()) if (overlaps(f) > 0 && overlapExamples.size < 6) {
                        val keys = f.shown.keys.toList()
                        for (i in f.boxes.indices) for (j in f.boxes.indices) if (i != j && (f.boxes[i].overlaps(f.boxes[j]) || f.boxes[i].overlaps(f.marks[j])))
                            overlapExamples += "${lv.key} fov $fov at ${aims[ai].bearingDeg}: ${keys[i]} / ${keys[j]}" + (if (f.boxes[i].overlaps(f.boxes[j])) " (names)" else " (mark)")
                    }
                }
                for (i in aims.indices) {
                    val f = byLevel.getValue(NameLevel.FEWER)[i].shown.keys
                    val n = byLevel.getValue(NameLevel.NORMAL)[i].shown.keys
                    val m = byLevel.getValue(NameLevel.MORE)[i].shown.keys
                    if (!n.containsAll(f) || !m.containsAll(n)) nestingViolations++
                }
                pan["fov${fov.roundToInt()}"] = row
                perFrame["fov${fov.roundToInt()}"] = names
            }
        }
        report["pan"] = pan
        report["namesPerFrame"] = perFrame
        report["microPan"] = timings.time("microPan") {
            val aims = (0 until 1800).map { aimAt(it * 0.2, 60.0) }
            val (tf, tm) = churn(aims.map { today(it) })
            val (nf, nm) = churn(aims.map { stable(normal.fine, normal.ranked, it) })
            linkedMapOf("today" to linkedMapOf("flips" to tf, "moves" to tm), "normal" to linkedMapOf("flips" to nf, "moves" to nm))
        }
        // The zoom: 100 to 10 degrees and back at every 30 degrees of bearing; names lost going in.
        report["zoom"] = timings.time("zoom") {
            val fovs = generateSequence(PanoramaAim.MAX_FOV_DEG) { (it / 1.1).takeIf { f -> f >= PanoramaAim.MIN_FOV_DEG } }.toList()
            fun losses(frames: List<Frame>): Int = frames.zipWithNext().sumOf { (a, b) -> a.shown.keys.count { it in b.onView && it !in b.shown } }
            val row = linkedMapOf<String, Any?>()
            var t = 0
            val lv = levels.associate { it.level to 0 }.toMutableMap()
            var reverse = 0
            for (b in 0 until 360 step 30) {
                t += losses(fovs.map { today(aimAt(b.toDouble(), it)) })
                for (l in levels) {
                    val ins = fovs.map { stable(l.fine, l.ranked, aimAt(b.toDouble(), it)) }
                    lv[l.level] = lv.getValue(l.level) + losses(ins)
                    // Back out: every name shown going out was shown at the same zoom going in (the same frames).
                    if (l.level == NameLevel.NORMAL) {
                        val outs = fovs.reversed().map { stable(l.fine, l.ranked, aimAt(b.toDouble(), it)) }
                        reverse += outs.zip(ins.reversed()).count { (o, i) -> o.shown.keys != i.shown.keys }
                    }
                }
                for (fv in fovs) {
                    val sets = levels.map { stable(it.fine, it.ranked, aimAt(b.toDouble(), fv)).shown.keys }
                    if (!sets[1].containsAll(sets[0]) || !sets[2].containsAll(sets[1])) nestingViolations++
                }
            }
            row["steps"] = fovs.size
            row["today"] = t
            for ((k, v) in lv) row[k.key] = v
            row["outDiffersFromIn"] = reverse
            row
        }
        // A finer step landing: the names shown on the coarse sweep's layout that the fine one's drops (mark on the view in both).
        report["finerStep"] = levels.associate { l ->
            var lost = 0
            var frames = 0
            for (fov in listOf(100.0, 60.0, 30.0, 10.0)) for (b in 0 until 360 step 5) {
                val a = stable(l.coarse, ranked(coarse, null), aimAt(b.toDouble(), fov))
                val c = stable(l.fine, l.ranked, aimAt(b.toDouble(), fov))
                lost += a.shown.keys.count { it in c.onView && it !in c.shown }
                frames++
            }
            l.level.key to linkedMapOf("frames" to frames, "namesLost" to lost, "coarseNames" to l.coarse.names.size, "fineNames" to l.fine.names.size)
        }
        // Tilt and roll (the layout is unrolled; overlaps found are figures, not a fallback).
        report["tilt"] = timings.time("tilt") {
            val tilts = listOf(-60.0, -45.0, -30.0, -15.0, 0.0, 15.0, 30.0, 45.0, 60.0)
            linkedMapOf("tiltsDeg" to tilts, "frames" to tilts.size * 12) + levels.associate { l ->
                l.level.key to tilts.sumOf { t -> (0 until 360 step 30).sumOf { b -> overlaps(stable(l.fine, l.ranked, PanoramaAim.follow(b.toDouble(), t, 0.0, 60.0))) } }
            }.mapValues { (_, v) -> linkedMapOf("overlaps" to v) }
        }
        report["roll"] = timings.time("roll") {
            val rolls = (-90..90 step 10).map { it.toDouble() }
            val rows = linkedMapOf<String, Any?>("rollsDeg" to listOf(-90, 90, 10), "frames" to rolls.size * 12)
            for (l in levels) {
                var n = 0
                var worst = 0.0
                for (r in rolls) for (b in 0 until 360 step 30) {
                    val o = overlaps(stable(l.fine, l.ranked, PanoramaAim.follow(b.toDouble(), aimAt(b.toDouble(), 60.0).tiltDeg, r, 60.0)))
                    n += o
                    if (o > 0 && kotlin.math.abs(r) > worst) worst = kotlin.math.abs(r)
                }
                // The least roll at which any overlap shows.
                val first = rolls.filter { it >= 0 }.firstOrNull { r -> (0 until 360 step 30).any { b ->
                    overlaps(stable(l.fine, l.ranked, PanoramaAim.follow(b.toDouble(), aimAt(b.toDouble(), 60.0).tiltDeg, r, 60.0))) > 0 ||
                        overlaps(stable(l.fine, l.ranked, PanoramaAim.follow(b.toDouble(), aimAt(b.toDouble(), 60.0).tiltDeg, -r, 60.0))) > 0 } }
                rows[l.level.key] = linkedMapOf("overlaps" to n, "firstAtRollDeg" to first)
            }
            rows
        }
        report["overlapsUnrolled"] = overlapsUnrolled
        report["overlapExamples"] = overlapExamples.distinct().take(8)
        report["nestingViolations"] = nestingViolations

        // The jitter: ten positions about d apart round the point (a star on a circle d across, as a fix wanders), the state
        // carried; frames every 10 degrees at 60.
        if (!noJitter) report["jitter"] = timings.time("jitter") {
            linkedMapOf<String, Any?>().also { j ->
                for (d in listOf(5.0, 100.0)) {
                    val mPerDegLon = 111_320.0 * cos(lat * PI / 180)
                    var state: SkyNames.State? = normal.fine.state
                    val stableFrames = ArrayList<List<Frame>>()
                    val todayFrames = ArrayList<List<Frame>>()
                    var layoutChanges = 0
                    var lastKeys: Set<String>? = null
                    val changed = ArrayList<String>()
                    for (k in 0 until 10) {
                        val a = k * 144.0 * PI / 180
                        val s = sky(lat + d / 2 * cos(a) / 111_320.0, lon + d / 2 * kotlin.math.sin(a) / mPerDegLon, 0.25)
                        val r = ranked(s, state)
                        val l = SkyNames.layout(r, lensSpace, text, dp, NameLevel.NORMAL, state)
                        state = l.state
                        val keys = l.names.map { it.label.key }.toSet()
                        lastKeys?.let {
                            layoutChanges += (keys - it).size + (it - keys).size
                            if (changed.size < 12) {
                                val cand = r.map { x -> x.label.key }.toSet()
                                for (x in keys - it) changed += "step $k in: $x"
                                for (x in it - keys) changed += "step $k out: $x" + (if (x in cand) " (still a candidate)" else " (no longer a candidate)")
                            }
                        }
                        lastKeys = keys
                        val aims = (0 until 360 step 10).map { aimAt(it.toDouble(), 60.0) }
                        stableFrames += aims.map { stable(l, r, it) }
                        val tr = HorizonLabels.rank(PeakRim.labels(Viewshed.peaks(terrain, s.outer, found)))
                        todayFrames += aims.map { today(it, s, tr) }
                    }
                    fun across(f: List<List<Frame>>): Pair<Int, Int> {
                        var fl = 0
                        var mv = 0
                        for (i in 0 until f[0].size) churn(f.map { it[i] }).let { (a, b) -> fl += a; mv += b }
                        return fl to mv
                    }
                    val (tf, tm) = across(todayFrames)
                    val (nf, nm) = across(stableFrames)
                    j["${d.roundToInt()}m"] = linkedMapOf("today" to linkedMapOf("flips" to tf, "moves" to tm), "normal" to linkedMapOf("flips" to nf, "moves" to nm, "layoutChanges" to layoutChanges, "changedSample" to changed.take(12)))
                }
            }
        }

        // The round plot: North up (the ring labels kept off) and turning (Phone orientation), and today's.
        val side = rimDp * dp
        val rim0 = RimGeometry.of(side, side, dp, 0.0)
        val blocked = (listOf(0.0) + LookDown.RINGS).map { el -> rim0.ringLabel(el, ringText.stringWidth(LookDown.ringLabel(el, false)).toDouble(), -ringText.ascent.toDouble(), ringText.descent.toDouble()) }
        val north = SkyNames.layout(normal.ranked, SkyNames.Space.Rim(rim0, 0.0, blocked), text, dp)
        fun rimFrame(l: SkyNames.Layout, rot: Double): Frame {
            val g = RimGeometry.of(side, side, dp, rot)
            val p = l.onRim(g).map { (n, m) -> n.at(m, dp) to m }
            return Frame(p.associate { (x, m) -> x.label.key to ((x.x - m.x) to (x.y - m.y)) }, normal.ranked.map { it.label.key }.toSet(), p.map { it.first.box }, p.map { it.first.mark })
        }
        val rotations = (0 until 360 step 5).map { it.toDouble() } + 0.0
        fun ringsAt(g: RimGeometry) = (listOf(0.0) + LookDown.RINGS).map { el -> g.ringLabel(el, ringText.stringWidth(LookDown.ringLabel(el, false)).toDouble(), -ringText.ascent.toDouble(), ringText.descent.toDouble()) }
        val todayRim = rotations.map { rot ->
            val g = RimGeometry.of(side, side, dp, rot)
            val p = HorizonLabels.place(g, todayRanked, text.width, text.ascent, text.descent, ringsAt(g))
            Frame(p.associate { it.label.key to (0.0 to 0.0) }, todayRanked.map { it.label.key }.toSet(), p.map { it.box }, p.map { it.mark })
        }
        // Phone orientation: a full turn in 5 degree steps; laid out again (the last kept) once past the arc.
        var turnAt = 0.0
        var turning = SkyNames.layout(normal.ranked, SkyNames.Space.Rim(rim0, SkyNames.TURN_ARC_DEG, blocked), text, dp)
        val turning0 = turning
        var relayouts = 0
        var turnMs = turning.ms
        val turningFrames = rotations.map { rot ->
            if (kotlin.math.abs(((rot - turnAt) % 360 + 540) % 360 - 180) > SkyNames.TURN_ARC_DEG) {
                val g = RimGeometry.of(side, side, dp, rot)
                turning = SkyNames.layout(normal.ranked, SkyNames.Space.Rim(g, SkyNames.TURN_ARC_DEG, ringsAt(g)), text, dp, prev = turning.state)
                turnAt = rot
                relayouts++
                turnMs = maxOf(turnMs, turning.ms)
            }
            rimFrame(turning, rot)
        }
        report["rim"] = linkedMapOf(
            "sideDp" to rimDp,
            "today" to linkedMapOf("names" to todayRim[0].shown.size, "rotationFlips" to churn(todayRim).first, "rotationMoves" to churn(todayRim).second),
            "north" to linkedMapOf("names" to north.names.size, "overlaps" to overlaps(rimFrame(north, 0.0)), "layoutMs" to r2(north.ms)),
            "turning" to linkedMapOf("arcDeg" to SkyNames.TURN_ARC_DEG, "names" to turningFrames.map { it.shown.size }.average().let(::r2), "rotationsDeg" to listOf(0, 360, 5),
                "relayouts" to relayouts, "rotationFlips" to churn(turningFrames).first, "rotationMoves" to churn(turningFrames).second,
                "overlaps" to turningFrames.sumOf(::overlaps), "layoutMsMax" to r2(turnMs)),
        )

        // The layouts and the names at Normal with the widest view each shows at.
        report["layouts"] = levels.associate { l ->
            l.level.key to linkedMapOf("names" to l.fine.names.size, "considered" to l.fine.considered, "noRoom" to l.fine.noRoom, "ms" to r2(l.fine.ms), "coarseMs" to r2(l.coarse.ms))
        }
        report["names"] = normal.fine.names.map { n ->
            linkedMapOf("name" to n.label.name, "score" to r2(n.scored.score), "fromFovDeg" to fovOf(n.leastK), "distanceKm" to r2(n.label.distanceM / 1000),
                "bearingDeg" to r2(n.label.bearingDeg), "angleDeg" to r2(n.label.angleDeg), "dominant" to n.label.dominant, "place" to n.place, "leader" to (n.leader != null))
        }
        expect?.let { e ->
            report["expected"] = e.split(",").map { it.trim().replace('_', ' ') }.filter { it.isNotEmpty() }.associateWith { want ->
                val n = normal.fine.names.firstOrNull { it.label.name.equals(want, ignoreCase = true) }
                val c = normal.ranked.indexOfFirst { it.label.name.equals(want, ignoreCase = true) }
                linkedMapOf("named" to (n != null), "fromFovDeg" to n?.let { fovOf(it.leastK) }, "rank" to if (c < 0) null else c + 1)
            }
        }

        // The strip: six frames round the circle at 60 degrees (Normal), today's at the same bearings, the round plots.
        val outFile = out ?: File("out/${area ?: "point"}-sky-names.png")
        timings.time("png") {
            val start = normal.fine.names.firstOrNull { it.label.dominant }?.label?.bearingDeg ?: 0.0
            val bearings = (0 until 6).map { PanoramaAim.wrapDeg(start + it * 60.0) }
            val frames = bearings.map { b -> PanoramaRender.draw(aimAt(b, 60.0), w, h, dp, fine, normal.ranked, stable = true).image } +
                bearings.map { b -> PanoramaRender.draw(aimAt(b, 60.0), w, h, dp, fine, todayRanked, stable = false).image }
            val rims = listOf(drawRim(rim0, north, side, dp, "North up"), drawRim(RimGeometry.of(side, side, dp, 20.0), turning0, side, dp, "Phone, turned 20"))
            val scale = 0.5
            val fw = (w * scale).roundToInt()
            val fh = (h * scale).roundToInt()
            val rs = (side * scale).roundToInt()
            val strip = BufferedImage(fw * 6, fh * 2 + rs, BufferedImage.TYPE_INT_RGB)
            val g = strip.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.color = Color.WHITE
            g.fillRect(0, 0, strip.width, strip.height)
            for ((i, f) in frames.withIndex()) g.drawImage(f, (i % 6) * fw, (i / 6) * fh, fw, fh, null)
            for ((i, r) in rims.withIndex()) g.drawImage(r, i * rs, fh * 2, rs, rs, null)
            g.color = Color(0xB0, 0x30, 0x10)
            g.font = RenderFonts.bold(14.0)
            g.drawString("stable rule, Normal", 6, 16)
            g.drawString("today", 6, fh + 16)
            g.dispose()
            outFile.absoluteFile.parentFile.mkdirs()
            ImageIO.write(strip, "png", outFile)
        }
        report["output"] = outFile.path
        report["timingsMs"] = timings.ms
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    /** The round plot as the phone draws it, simply: the rim and rings, the marks and the names of [l] on [g]. */
    private fun drawRim(g: RimGeometry, l: SkyNames.Layout, side: Double, dp: Double, title: String): BufferedImage {
        val n = side.roundToInt()
        val img = BufferedImage(n, n, BufferedImage.TYPE_INT_RGB)
        val gr = img.createGraphics()
        gr.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        gr.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        gr.color = Color(0xF4, 0xF7, 0xFA)
        gr.fillRect(0, 0, n, n)
        gr.color = Color(120, 120, 120)
        gr.stroke = BasicStroke((1 * dp).toFloat())
        for (el in listOf(0.0, 30.0, 60.0)) {
            val r = g.radius * LookDown.plotFraction(el, g.down, g.beyondDeg)
            gr.draw(Ellipse2D.Double(g.cx - r, g.cy - r, 2 * r, 2 * r))
        }
        val north = g.at(0.0, 0.0)
        gr.draw(Line2D.Double(g.cx, g.cy, north.x, north.y))
        val font = RenderFonts.regular(PanoramaRender.NAME_DP * dp)
        gr.font = font
        val fm = gr.fontMetrics
        val s = 5 * dp
        for ((nm, m) in l.onRim(g)) {
            val p = nm.at(m, dp)
            gr.color = Color(25, 25, 25)
            gr.fill(Path2D.Double().apply { moveTo(m.x, m.y - s * 1.7); lineTo(m.x + s, m.y); lineTo(m.x - s, m.y); closePath() })
            p.leader?.let { (_, b) -> gr.stroke = BasicStroke((1 * dp).toFloat()); gr.draw(Line2D.Double(m.x, m.y - s * 1.7, b.x, b.y)) }
            gr.color = Color(255, 255, 255, 215)
            gr.fill(RoundRectangle2D.Double(p.box.left, p.box.top, p.box.right - p.box.left, p.box.bottom - p.box.top, 4 * dp, 4 * dp))
            gr.color = Color(20, 20, 20)
            gr.drawString(p.label.name, (p.x - fm.stringWidth(p.label.name) / 2.0).toFloat(), p.y.toFloat())
        }
        gr.color = Color(0xB0, 0x30, 0x10)
        gr.font = RenderFonts.bold(12 * dp)
        gr.drawString(title, (6 * dp).toFloat(), (16 * dp).toFloat())
        gr.dispose()
        return img
    }
}
