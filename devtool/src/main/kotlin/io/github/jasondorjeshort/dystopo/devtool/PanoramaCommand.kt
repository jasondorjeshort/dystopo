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
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.dem.RayMarch
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.horizon.Enu
import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.PhoneAttitude
import io.github.jasondorjeshort.dystopo.horizon.Quat
import io.github.jasondorjeshort.dystopo.horizon.LayeredSkyline
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.OffView
import io.github.jasondorjeshort.dystopo.horizon.OffViewArrow
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import io.github.jasondorjeshort.dystopo.horizon.PanoramaScene
import io.github.jasondorjeshort.dystopo.horizon.PanoramaSweep
import io.github.jasondorjeshort.dystopo.horizon.PanoramaText
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import io.github.jasondorjeshort.dystopo.horizon.NameLevel
import io.github.jasondorjeshort.dystopo.horizon.SkyGround
import io.github.jasondorjeshort.dystopo.horizon.SkyNames
import io.github.jasondorjeshort.dystopo.horizon.TileClasses
import io.github.jasondorjeshort.dystopo.png.TerrariumPngDecoder
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.awt.BasicStroke
import java.awt.Color
import java.awt.FontMetrics
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.tan

/**
 * T322, T324: the Panorama view in devtool: the skyline from a point at several ranges ([LayeredSkyline]) swept at the
 * steps [PanoramaSweep] proposes for the zoom, and the scene [PanoramaScene] builds for an aim ([PanoramaAim]: the aim at
 * opening unless `--tilt` or `--fov` is given) drawn as the phone draws it: the layers' outlines far to near, the level
 * line, the bearing tape, the pack's peaks named, the zoom buttons' corner, and with `--target` the edge arrow and its
 * line ([OffView]). A JSON report of the aim, the sweeps, the names placed and left out with their reasons, the target and
 * the scene's build time. T329: `--roll` and a tilt past Drag's -45 draw a Follow aim ([PanoramaAim.follow]); `--attitude`
 * with `--rotation` draws the aim [PhoneAttitude] derives from a rotation vector and prints it with its axes. T437: `marks`,
 * each skyline peak's mark against the drawn skyline and a reference march ([PanoramaMarks]); `--no-refine` sweeps as
 * before T437 (no crest refinement), the before of its measurements. T545 (ADR 0087): `--water` keeps the view range's
 * record of the visible ground and classes it from the names read's tiles (`--pack` or `--peaks-online`) into spans drawn
 * between the layers ([PanoramaWater]); `--classes all` adds land cover; `--reference` checks the spans against a
 * brute-force march and counts the water in sight no span touches.
 */
class PanoramaCommand : CliktCommand(name = "panorama") {
    override fun help(context: Context) =
        "The Panorama view from a point: the skyline at several ranges drawn far to near through a lens (bearing, tilt, roll, " +
            "field of view, or a phone's rotation vector; the aim at opening by default), the bearing tape, the level line, the peak names and an optional " +
            "target's edge arrow (PNG), with the names placed, the labels left out, the sweeps' timings and the scene's build time (JSON)."

    private val area by option("--area", help = "Named area: its centre is the default point and out/<area>-outdoors.pmtiles the default pack")
    private val from by option("--from", help = "lat,lon of the observer (default: the area's centre)")
    private val bearing by option("--bearing", help = "Bearing at the view's centre, degrees true (default: toward the highest skyline peak, else the highest skyline)").double()
    private val tilt by option("--tilt", help = "Tilt from the level, degrees (-90 to 90; past -45, Drag's limit, the aim follows the phone; default: the level line two thirds down)").double()
    private val roll by option("--roll", help = "Roll, degrees (positive: the phone turned clockwise); the aim follows the phone").double()
    private val attitude by option("--attitude", help = "The phone's rotation vector x,y,z,w (as the sensor gives it); the aim follows it, the vector's north taken as true")
    private val rotation by option("--rotation", help = "The display's rotation with --attitude, degrees").choice("0", "90", "180", "270").default("0")
    private val fov by option("--fov", help = "Field of view across the width, degrees (10 to 100; default 60)").double()
    private val width by option("--width", help = "Plot width, px").int().default(1080)
    private val height by option("--height", help = "Plot height, px (default three quarters of the width: the phone's plot upright)").int()
    private val dp by option("--dp", help = "px per dp (2.625: a 411 dp wide phone at 1080 px)").double().default(2.625)
    private val rangeKm by option("--range-km", help = "The view range, km (the farthest skyline; the app's view range, at most 100; default 100). With --eye-m 300 or more the reach aloft: at most 200, the default (T532)").double()
    private val stepDeg by option("--step-deg", help = "Sweep at this bearing step alone, degrees (default: the coarse and the fine step the zoom needs)").double()
    private val eye by option("--eye-m", help = "Eye height above the ground, metres").double().default(Viewshed.EYE_HEIGHT_M)
    private val source by option("--source", help = "Elevation source (when no --dem is given)").choice(*ElevationSource.ids.toTypedArray()).default("best")
    private val dem by option("--dem", help = "DEM pack (Terrarium PMTiles, e.g. the phone's own pack) to read instead of --source").file(mustExist = true, canBeDir = false)
    private val pack by option("--pack", help = "Outdoors vector pack for the peaks (default out/<area>-outdoors.pmtiles when it exists)").file(mustExist = true, canBeDir = false)
    private val target by option("--target", help = "elevation,bearing (degrees) of a picked thing: its edge arrow and line when it is off the view")
    private val targetName by option("--target-name", help = "The target's name in its line").default("Target")
    private val noRefine by option("--no-refine", help = "Sweep without the crest refinement (as before T437), to measure what it changes").flag()
    private val peaksOnline by option("--peaks-online", help = "Read the peaks from the public online map's tiles (cached, one request at a time) instead of a pack, as the phone's online names do").flag()
    private val water by option("--water", help = "T545: keep the visible ground of the view range's sweep and draw the water seen in it (classes from the peaks' tiles: --pack or --peaks-online)").flag()
    private val classes by option("--classes", help = "T545, with --water: water (the default) or all (land cover too, the debug switch)").choice("water", "all").default("water")
    private val reference by option("--reference", help = "T545, with --water: check the spans against a brute-force march and count the water polygons in sight that no span touches (slow)").flag()
    private val noAlong by option("--no-along", help = "T546, with --water: look each rise up at its point only (as T545 did), not for any water since the sample before (the narrow-water lookup), to measure what it adds").flag()
    private val out by option("--out", help = "Output PNG (default out/<area>-panorama-b<bearing>-t<tilt>-f<fov>.png)").file()

    override fun run() {
        val box = area?.let { Areas.resolve(it, null).second }
        val (lat, lon) = from?.let(::parseLatLon)
            ?: box?.let { (it.south + it.north) / 2 to (it.west + it.east) / 2 }
            ?: throw UsageError("--from or --area is required")
        // T532: from 300 m above the ground the phone's Panorama reads the look-down's windows and reach (PanoramaReach).
        val aloft = LookDown.aloft(eye)
        val maxRangeM = if (aloft) LookDown.RANGE_M else Viewshed.MAX_RANGE_M
        val rangeM = (rangeKm?.times(1000)) ?: maxRangeM
        val w = width.toDouble()
        val h = (height ?: (width * 3 / 4)).toDouble()
        if (rangeM <= 0 || rangeM > maxRangeM) throw UsageError("--range-km must be in (0, ${maxRangeM / 1000}]")
        fov?.let { if (it < PanoramaAim.MIN_FOV_DEG || it > PanoramaAim.MAX_FOV_DEG) throw UsageError("--fov must be in [${PanoramaAim.MIN_FOV_DEG}, ${PanoramaAim.MAX_FOV_DEG}]") }
        tilt?.let { if (it < PanoramaAim.FOLLOW_MIN_TILT_DEG || it > PanoramaAim.FOLLOW_MAX_TILT_DEG) throw UsageError("--tilt must be in [${PanoramaAim.FOLLOW_MIN_TILT_DEG}, ${PanoramaAim.FOLLOW_MAX_TILT_DEG}]") }
        val q = attitude?.let(::parseQuat)
        if (q != null && (bearing != null || tilt != null || roll != null)) throw UsageError("--attitude gives the bearing, the tilt and the roll; leave those out")
        val rotationDeg = rotation.toInt()
        stepDeg?.let { if (it <= 0 || it > 5) throw UsageError("--step-deg must be in (0, 5]") }
        val targetDir = target?.let(::parseTarget)
        val fovDeg = fov ?: PanoramaAim.OPENING_FOV_DEG
        val steps = stepDeg?.let { listOf(it) } ?: PanoramaSweep.steps(fovDeg, w)
        val timings = Timings()
        val plan = Viewshed.plan(lat, lon, minOf(rangeM, Viewshed.MAX_RANGE_M))
        val provenance = LinkedHashSet<String>()
        var attribution = ""
        val demFile = dem
        val read: (MercatorWindow) -> ElevationGrid = if (demFile != null) {
            val reader = PmtilesReader.open(FileRangeSource(demFile), Gzip.decompressors)
            val hd = reader.header
            val pyramid = DemPyramid(hd.minZoom, hd.maxZoom, TerrariumPngDecoder(ZlibInflate.decompressor, imageIoDecoder), cacheTiles = 512) { z, x, y ->
                synchronized(reader) { reader.tile(z, x, y) }
            }
            ({ win -> pyramid.window(win.zoom, win.x0, win.y0, win.width, win.height) })
        } else {
            val src = ElevationSource.byId(source)
            ({ win ->
                val r = src.fetch(win)
                provenance += r.provenance
                attribution = r.attribution(src)
                r.grid
            })
        }
        val terrain = timings.time("fetch") { if (aloft) Terrain.read(Horizon.windowsAloft(lat, lon, 14, rangeM), read) else Viewshed.terrain(plan, read) }
        val ranges = LayeredSkyline.ranges(rangeM)
        if ((reference || classes != "water" || noAlong) && !water) throw UsageError("--reference, --classes and --no-along need --water")
        // T545 (ADR 0087 item 2): the record on the view range's sweep at 0.5 degree, or the 1 degree one where it is the finest.
        val recordStep = PanoramaWater.recordStep(steps)
        // Coarse to fine, as the phone sweeps; the finest is drawn.
        val sweeps = steps.map { s ->
            timings.time("sweep.$s") {
                val keep = water && s == recordStep
                if (!noRefine) LayeredSkyline.sweep(terrain, lat, lon, ranges, s, eye, record = keep)
                else {
                    val ms = ArrayList<Long>()
                    val profiles = ranges.mapIndexed { i, r ->
                        val t0 = System.nanoTime()
                        Horizon.sweep(terrain, lat, lon, s, r, eye, refine = false, record = keep && i == ranges.lastIndex).also { ms += (System.nanoTime() - t0) / 1_000_000 }
                    }
                    LayeredSkyline(ranges, profiles, ms)
                }
            }
        }
        val skyline = sweeps.last()
        val ground = if (!water) null else sweeps.firstNotNullOfOrNull { it.ground }
            ?: timings.time("sweep.record") { Horizon.sweep(terrain, lat, lon, recordStep, rangeM, eye, refine = !noRefine, record = true).ground }

        val packFile = if (peaksOnline) null else pack ?: area?.let { File("out/$it-outdoors.pmtiles").takeIf { f -> f.isFile } }
        // The names read's tiles (T545: the water's class source too) and its coarsest zoom.
        var namesTiles: ((Int, Int, Int) -> ByteArray?)? = null
        // T532: aloft the names reach the look-down's 120 km, as the phone's.
        val namesM = if (aloft) minOf(rangeM, LookDown.NAMES_M) else rangeM
        var namesZoom = Viewshed.peakZoom(lat, namesM)
        val found: List<Peak> = if (peaksOnline) {
            // T468: the public OpenMapTiles-schema source's mountain_peak layer, as the phone's online names read it.
            val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
            namesTiles = { tz, tx, ty -> live.openFreeMap(tz, tx, ty).bytes.takeIf { it.isNotEmpty() } }
            timings.time("peaks.read") { Viewshed.readPeaks(namesTiles!!, lat, lon, namesM) }
        } else if (packFile != null) {
            val reader = PmtilesReader.open(FileRangeSource(packFile), Gzip.decompressors)
            val z = minOf(Viewshed.peakZoom(lat, namesM), reader.header.maxZoom)
            namesZoom = z
            namesTiles = { tz, tx, ty -> if (tz < reader.header.minZoom || tz > reader.header.maxZoom) null else synchronized(reader) { reader.tile(tz, tx, ty) } }
            timings.time("peaks.read") { Viewshed.readPeaks(namesTiles!!, lat, lon, namesM, z) }
        } else emptyList()
        // T545 (ADR 0087 item 4): the classes after the sweep, from the tiles the names read reads.
        val classSource = if (ground == null) null else TileClasses(namesTiles ?: { _, _, _ -> null }, lat, rangeM, landCover = classes == "all", coarsest = namesZoom)
        val spans = if (ground != null && classSource != null) timings.time("water.spans") { SkyGround.spans(ground, classSource, along = !noAlong) } else null
        val views = timings.time("peaks.test") { PanoramaRender.peakViews(terrain, skyline, found) }
        val ranked = SkyNames.rank(PeakRim.labels(views)) // T514: the stable rule's score
        val centre = bearing ?: PanoramaRender.defaultBearing(skyline, ranked)
        val opening = PanoramaAim.opening(w, h, centre, fovDeg)
        val t = tilt ?: opening.tiltDeg
        val aim = when {
            q != null -> PanoramaAim.follow(PhoneAttitude.axes(q, rotationDeg), fovDeg)
            roll != null || t < PanoramaAim.MIN_TILT_DEG -> PanoramaAim.follow(opening.bearingDeg, t, roll ?: 0.0, fovDeg)
            else -> PanoramaAim(opening.bearingDeg, t, fovDeg)
        }
        val marks = timings.time("marks") { PanoramaMarks.of(terrain, skyline.outer, views) }
        val drawn = timings.time("render") { PanoramaRender.draw(aim, w, h, dp, skyline, ranked, targetDir?.let { Triple(targetName, it.first, it.second) }, ground = spans) }
        val cost = PanoramaRender.sceneCost(drawn)

        val name = area ?: "point"
        val rollPart = if (aim.follow) "-r${aim.rollDeg.roundToInt()}" else ""
        val outFile = out ?: File("out/$name-panorama-b${aim.bearingDeg.roundToInt()}-t${aim.tiltDeg.roundToInt()}$rollPart-f${aim.fovDeg.roundToInt()}.png")
        timings.time("write") {
            outFile.absoluteFile.parentFile.mkdirs()
            ImageIO.write(drawn.image, "png", outFile)
        }
        val scene = drawn.scene
        val farthestPeak = views.maxOfOrNull { it.distanceM }
        val waterJson = if (ground != null && spans != null && classSource != null) timings.time("water.report") {
            PanoramaWater.report(
                terrain, plan, lat, lon, rangeM, eye, recordStep, ground, spans, classSource,
                source = if (peaksOnline) "online" else packFile?.let { "pack:${it.name}" }, reference = reference, noRefine = noRefine,
                drawn = drawn, skyline = skyline, ranked = ranked, w = w, h = h, dp = dp,
            )
        } else null
        val report = linkedMapOf<String, Any?>(
            "command" to "panorama", "area" to area, "from" to listOf(lat, lon),
            "source" to if (demFile != null) "dem:${demFile.name}" else source,
            "aim" to linkedMapOf(
                "bearingDeg" to r1(aim.bearingDeg), "tiltDeg" to r2(aim.tiltDeg), "rollDeg" to r2(aim.rollDeg), "fovDeg" to aim.fovDeg,
                "follow" to aim.follow, "opening" to (tilt == null && fov == null && roll == null && q == null),
                "width" to w, "height" to h, "dp" to dp, "pxPerDegAtCentre" to r2(scene.lens.pxPerDegAtCentre), "levelY" to scene.level?.let { r1(it[1]) },
                "level" to scene.level?.map { r1(it) },
                "axes" to aim.axes?.let { a -> linkedMapOf("forward" to enu(a.forward), "right" to enu(a.right), "up" to enu(a.up)) },
            ),
            "attitude" to q?.let { linkedMapOf("x" to it.x, "y" to it.y, "z" to it.z, "w" to it.w, "rotationDeg" to rotationDeg, "north" to "the vector's (magnetic on a phone), taken as true") },
            "eyeM" to eye, "aloft" to aloft, "rangeKm" to rangeM / 1000, "terrainCells" to terrain.layers.sumOf { it.window.width.toLong() * it.window.height }, // T532
            "steps" to steps, "refine" to !noRefine,
            // T545: the drawn skylines' hash (every profile's angles, distances and reach, bit for bit): equal with and without --water.
            "skylineHash" to PanoramaWater.skylineHash(sweeps),
            "sweeps" to sweeps.map { s ->
                linkedMapOf("stepDeg" to s.stepDeg, "samples" to s.profiles.sumOf { it.samples }, "ms" to s.sweepMs.sum(), "perRangeMs" to s.sweepMs)
            },
            "skylines" to skyline.profiles.mapIndexed { i, p ->
                linkedMapOf(
                    "rangeKm" to ranges[i] / 1000, "samples" to p.samples, "bearingsWithoutData" to p.bearingsWithoutData,
                    "maxAngleDeg" to r2(p.angleDeg.max()), "maxAngleBearingDeg" to r1(p.bearingDeg(p.highest)),
                    "medianReachedKm" to r1(p.reachedM.sorted()[p.size / 2] / 1000),
                    "rings" to scene.layers.first { it.index == i }.rings.size, "outlinePoints" to scene.layers.first { it.index == i }.rings.sumOf { it.size / 2 },
                )
            },
            "pack" to packFile?.path, "peaksOnline" to peaksOnline, "peaksRead" to found.size, "candidates" to ranked.size,
            "farthestPeakKm" to farthestPeak?.let { r1(it / 1000) },
            "named" to scene.names.map { n ->
                val p = n.placed
                linkedMapOf("name" to p.label.name, "x" to r1(p.x), "y" to r1(p.y), "markX" to r1(n.markX), "markY" to r1(n.markY),
                    "distanceKm" to r1(p.label.distanceM / 1000), "bearingDeg" to r1(p.label.bearingDeg), "angleDeg" to r2(p.label.angleDeg),
                    "score" to r2(p.scored.score), "dominant" to p.label.dominant, "leader" to (p.leader != null))
            },
            "marks" to PanoramaMarks.json(marks, skyline.outer, views),
            "dominant" to ranked.firstOrNull { it.label.dominant }?.label?.name,
            "closest" to ranked.minByOrNull { it.label.distanceM }?.label?.name,
            "leftOut" to scene.leftOut.map { l ->
                linkedMapOf("name" to l.label.name, "distanceKm" to r1(l.label.distanceM / 1000), "bearingDeg" to r1(l.label.bearingDeg),
                    "angleDeg" to r2(l.label.angleDeg), "reason" to l.reason)
            },
            "tape" to linkedMapOf(
                "tickStepDeg" to scene.tape.tickStepDeg, "labelStepDeg" to scene.tape.labelStepDeg, "ticks" to scene.tape.ticks.size,
                "labels" to scene.tape.labels.map { it.text }, "facing" to scene.tape.facing?.text,
            ),
            "target" to targetDir?.let { (el, az) ->
                val a = drawn.arrow
                linkedMapOf("name" to targetName, "elevationDeg" to el, "bearingDeg" to az, "onView" to (a == null),
                    "side" to a?.side?.word, "degrees" to a?.let { r1(it.degrees) }, "x" to a?.let { r1(it.x) }, "y" to a?.let { r1(it.y) }, "line" to a?.text)
            },
            "sceneMs" to linkedMapOf("builds" to cost.builds, "frame" to r2(cost.frameMs), "layout" to drawn.layout?.let { r2(it.ms) }),
            "water" to waterJson,
            "terrainLayers" to terrain.layers.map { l -> linkedMapOf("zoom" to l.window.zoom, "width" to l.window.width, "height" to l.window.height, "cellM" to r1(l.window.cellSizeMeters)) },
            "output" to outFile.path,
            "timingsMs" to timings.ms,
            "provenance" to provenance.toList(),
            "attribution" to attribution,
        )
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    private fun parseLatLon(s: String): Pair<Double, Double> {
        val p = s.split(",").map { it.trim().toDoubleOrNull() }
        if (p.size != 2 || p.any { it == null }) throw UsageError("--from must be lat,lon (got $s)")
        return p[0]!! to p[1]!!
    }

    private fun parseQuat(s: String): Quat {
        val p = s.split(",").map { it.trim().toDoubleOrNull() }
        if (p.size !in 3..4 || p.any { it == null }) throw UsageError("--attitude must be x,y,z,w (or x,y,z) of the rotation vector (got $s)")
        return PhoneAttitude.quat(p.map { it!! }.toDoubleArray()) ?: throw UsageError("--attitude must be a rotation (not of zero length; got $s)")
    }

    private fun enu(v: Enu) = listOf(r4(v.e), r4(v.n), r4(v.u))

    private fun parseTarget(s: String): Pair<Double, Double> {
        val p = s.split(",").map { it.trim().toDoubleOrNull() }
        if (p.size != 2 || p.any { it == null } || p[0]!! !in -90.0..90.0) throw UsageError("--target must be elevation,bearing in degrees (got $s)")
        return p[0]!! to p[1]!!
    }
}

private fun r1(d: Double) = (d * 10).roundToLong() / 10.0
private fun r2(d: Double) = (d * 100).roundToLong() / 100.0
private fun r4(d: Double) = (d * 10_000).roundToLong() / 10_000.0

/**
 * T437 (finding 2026-12-02-peak-marks-float-above-the-drawn-skyline): each skyline peak's mark against the drawn skyline
 * ([profile], the view range's at the finest step) and against a reference march of 0.1 percent steps with no refinement,
 * over the profile's bins within [Viewshed.snapWindowDeg] of the peak whose highest ground lies at the peak's distance
 * (as [Viewshed.snapMarks] counts them; every bin of the window when none does): `listedDeg` the angle of the listed height
 * at the node (the mark before T437), `markDeg` and `markBearingDeg` where the mark is drawn, `skylineDeg` the drawn
 * skyline's highest there, `referenceDeg` the reference's, `sagDeg` the one less the other, `gapDeg` the listed angle over
 * the drawn skyline, and `moveDeg` and `moveM` how far the mark moved from the listed point (on the sky, and across at the
 * peak's distance).
 */
object PanoramaMarks {
    class Mark(
        val view: PeakView, val bins: Int, val skylineDeg: Double, val referenceDeg: Double, val moveDeg: Double, val moveM: Double,
    ) {
        val sagDeg: Double get() = referenceDeg - skylineDeg
        val gapDeg: Double get() = view.angleDeg - skylineDeg
    }

    private const val DEG = PI / 180

    fun of(terrain: Terrain, profile: HorizonProfile, views: List<PeakView>): List<Mark> {
        val mpp = WebMercator.metersPerPixel(profile.lat, terrain.zoom, terrain.tileSize)
        val gx = terrain.gx(profile.lon)
        val gy = terrain.gy(profile.lat)
        val eye = profile.groundM + profile.observerHeightM
        val ref = RayMarch(terrain, profile.rangeM, 0.001, Horizon.REFRACTION_K, refine = false)
        val n = profile.size
        val cache = HashMap<Int, Double>()
        fun reference(i: Int): Double = cache.getOrPut(i) {
            val b = profile.bearingDeg(i) * DEG
            kotlin.math.atan(ref.maxTangent(gx, gy, eye, kotlin.math.sin(b), kotlin.math.cos(b), 1 / mpp, mpp)) / DEG
        }
        return views.filter { it.skyline }.map { v ->
            val w = Viewshed.snapWindowDeg(v.distanceM)
            val tol = maxOf(Viewshed.SNAP_DEPTH_M, Viewshed.SNAP_DEPTH_SHARE * v.distanceM)
            // T468: a window narrower than the bins may hold none (1 degree bins past about 57 km): the nearest bin.
            val window = (kotlin.math.ceil((v.bearingDeg - w) / profile.stepDeg).toInt()..kotlin.math.floor((v.bearingDeg + w) / profile.stepDeg).toInt()).map { it.mod(n) }
                .ifEmpty { listOf(kotlin.math.round(v.bearingDeg / profile.stepDeg).toInt().mod(n)) }
            val matched = window.filter { profile.distanceM[it] > 0 && abs(Viewshed.groundDistanceM(profile, profile.bearingDeg(it)) - v.distanceM) <= tol }
            val bins = matched.ifEmpty { window }
            val skyline = bins.maxOf { profile.angleDeg[it] }
            val reference = bins.maxOf { reference(it) }
            val dB = ((v.markBearingDeg - v.bearingDeg + 540) % 360) - 180
            val move = kotlin.math.hypot(v.markAngleDeg - v.angleDeg, dB * kotlin.math.cos(v.angleDeg * DEG))
            Mark(v, bins.size, skyline, reference, move, move * DEG * v.distanceM)
        }
    }

    /**
     * T468: a mark drawn above the drawn line at its own bearing (more than a millionth of a degree; bearings with no
     * data left out): none should be.
     */
    fun aboveLine(profile: HorizonProfile, v: PeakView): Boolean =
        profile.distanceAt(v.markBearingDeg) > 0 && v.markAngleDeg > profile.angleAt(v.markBearingDeg) + 1e-6

    /** T468: a peak drawn on the line at its own bearing (no top of the drawn line to snap to, or a tie lost). */
    fun fellBack(v: PeakView): Boolean = v.snapped && v.markBearingDeg == ((v.bearingDeg % 360) + 360) % 360

    /**
     * T468: why a mark fell back: `noBin` (the snap window holds no bin: bins wider than it), `noTop` (bins, none a top of
     * the drawn line), `topElsewhere` (a top, but its ground is not the peak's or it rises too far; or a tie lost).
     */
    fun why(profile: HorizonProfile, v: PeakView): String {
        val n = profile.size
        val w = Viewshed.snapWindowDeg(v.distanceM)
        val bins = (kotlin.math.ceil((v.bearingDeg - w) / profile.stepDeg).toInt()..kotlin.math.floor((v.bearingDeg + w) / profile.stepDeg).toInt()).map { it.mod(n) }
        if (bins.isEmpty()) return "noBin"
        val a = profile.angleDeg
        return if (bins.none { a[it] >= a[(it + 1) % n] && a[it] >= a[(it - 1 + n) % n] }) "noTop" else "topElsewhere"
    }

    fun json(marks: List<Mark>, profile: HorizonProfile, views: List<PeakView>): Map<String, Any?> = linkedMapOf(
        "peaks" to marks.size, "snapped" to marks.count { it.view.snapped },
        // T468: of every peak tested: in sight, marks above the drawn line (none should be), and marks on the line at
        // the peak's own bearing (no top of the drawn line to snap to, or a tie lost) with why ([why]).
        "inSight" to views.count { it.visible }, "aboveLine" to views.count { aboveLine(profile, it) },
        "aboveLineNames" to views.filter { aboveLine(profile, it) }.map { it.peak.name },
        "fallback" to views.count(::fellBack),
        "fallbackWhy" to views.filter(::fellBack).groupingBy { why(profile, it) }.eachCount(),
        "stepDeg" to profile.stepDeg,
        "maxSagDeg" to marks.maxOfOrNull { it.sagDeg }?.let { (it * 1000).roundToLong() / 1000.0 },
        "maxGapDeg" to marks.maxOfOrNull { it.gapDeg }?.let { (it * 1000).roundToLong() / 1000.0 },
        "each" to marks.sortedBy { it.view.distanceM }.map { m ->
            val v = m.view
            fun r3(d: Double) = (d * 1000).roundToLong() / 1000.0
            linkedMapOf(
                "name" to v.peak.name, "distanceKm" to r1(v.distanceM / 1000), "bearingDeg" to r2(v.bearingDeg), "eleM" to v.eleM.roundToLong(),
                "listedDeg" to r3(v.angleDeg), "markDeg" to r3(v.markAngleDeg), "markBearingDeg" to r2(v.markBearingDeg), "snapped" to v.snapped,
                "skylineDeg" to r3(m.skylineDeg), "referenceDeg" to r3(m.referenceDeg), "sagDeg" to r3(m.sagDeg), "gapDeg" to r3(m.gapDeg),
                "moveDeg" to r3(m.moveDeg), "moveM" to m.moveM.roundToLong(), "bins" to m.bins,
            )
        },
    )
}

/**
 * T322, T324: the Panorama drawn from a [PanoramaScene], as the phone's Canvas draws it: the sky shaded by elevation, each
 * layer's outline filled far to near (the nearest darkest) with its ridge line darker, the level line dashed, the tape, the
 * candidates' triangles, the names on plates with their leader lines, the zoom buttons, and a target's edge arrow.
 */
object PanoramaRender {
    /** The names' and the tape's text sizes, dp. */
    const val NAME_DP = 12.0
    const val TAPE_TEXT_DP = 10.0

    /** The sky at the level and overhead, the farthest layer's tint and the nearest's. */
    private val SKY_LOW = Color(0xE8, 0xF0, 0xF6)
    private val SKY_HIGH = Color(0x9C, 0xC2, 0xE2)
    private val FAR = Color(0xB9, 0xC6, 0xD6)
    private val NEAR = Color(0x3C, 0x4E, 0x3E)

    /** The image, the [scene] it was drawn from, the text boxes drawn (where a golden compares loosely), the target's [arrow]; [rebuild] builds the scene again (for its cost). */
    class Drawn(
        val image: BufferedImage, val scene: PanoramaScene, val textBoxes: List<RimBox>, val arrow: OffViewArrow?,
        val rebuild: () -> PanoramaScene,
        /** T514: the names' layout the scene filters (null: T324's placing, `--rule today`). */
        val layout: SkyNames.Layout? = null,
    ) {
        val placed: List<HorizonLabels.Placed> get() = scene.names.map { it.placed }
    }

    /** The peaks of [found] tested on the terrain and the view range's skyline ([Viewshed.peaks], as the Horizon view does). */
    fun peakViews(terrain: Terrain, skyline: LayeredSkyline, found: List<Peak>): List<PeakView> = Viewshed.peaks(terrain, skyline.outer, found)

    /** The default centre: the dominant label's bearing (the highest skyline peak), else the outer skyline's highest bin. */
    fun defaultBearing(skyline: LayeredSkyline, ranked: List<HorizonLabels.Scored>): Double =
        ranked.firstOrNull { it.label.dominant }?.label?.bearingDeg ?: skyline.outer.bearingDeg(skyline.outer.highest)

    private fun mix(a: Color, b: Color, t: Double): Color = Color(
        (a.red + (b.red - a.red) * t).roundToInt(), (a.green + (b.green - a.green) * t).roundToInt(), (a.blue + (b.blue - a.blue) * t).roundToInt(),
    )

    fun text(fm: FontMetrics) = PanoramaText({ fm.stringWidth(it).toDouble() }, -fm.ascent.toDouble(), fm.descent.toDouble())

    /** The scene's build time over [builds] builds (T514: a frame filters the layout; no names held during a gesture). */
    class Cost(val builds: Int, val frameMs: Double)

    fun sceneCost(d: Drawn, builds: Int = 30): Cost {
        repeat(5) { d.rebuild() }
        val t0 = System.nanoTime()
        repeat(builds) { d.rebuild() }
        return Cost(builds, (System.nanoTime() - t0) / 1e6 / builds)
    }

    /**
     * The view of [aim] on a [width] by [height] px plot at [dp] over [skyline], naming [ranked], with [target] (name,
     * elevation, bearing) shown by its edge arrow when it is off the view, or ringed on it.
     */
    fun draw(
        aim: PanoramaAim, width: Double, height: Double, dp: Double, skyline: LayeredSkyline, ranked: List<HorizonLabels.Scored>,
        target: Triple<String, Double, Double>? = null,
        /** T514: the stable rule ([SkyNames]) at [level]; false: T324's placing per frame (`sky-names`' "today"). */
        stable: Boolean = true, level: NameLevel = NameLevel.DEFAULT,
        /** T545: the spans of the visible ground, drawn after their layer's fill (null: none, as before). */
        ground: SkyGround.Spans? = null,
    ): Drawn {
        val w = width.roundToInt()
        val h = height.roundToInt()
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val nameFont = RenderFonts.regular(NAME_DP * dp)
        val tapeFont = RenderFonts.regular(TAPE_TEXT_DP * dp)
        val nameText = text(g.getFontMetrics(nameFont))
        val tapeText = text(g.getFontMetrics(tapeFont))
        val zoomCorner = PanoramaScene.zoomCorner(width, height, dp)
        val layout = if (stable) SkyNames.layout(ranked, SkyNames.Space.Lens.of(width), nameText, dp, level) else null
        val scene = PanoramaScene.build(aim, width, height, dp, skyline, ranked, nameText, tapeText, listOf(zoomCorner), layout = layout, ground = ground)
        val rebuild = { PanoramaScene.build(aim, width, height, dp, skyline, ranked, nameText, tapeText, listOf(zoomCorner), layout = layout, ground = ground) }
        val lens = scene.lens
        val text = ArrayList<RimBox>()

        // The sky: from the level's tint to the overhead's at 60 degrees, along the centre column. T329: at a roll, between
        // where the level and 60 degrees up fall on the view's bearing (the same two points with no roll).
        val sky0: Pair<Double, Double>?
        val sky60: Pair<Double, Double>?
        if (aim.rollDeg == 0.0 && aim.axes == null) {
            fun rowOf(el: Double): Double? = (el - aim.tiltDeg).takeIf { abs(it) < 85 }?.let { lens.cy - lens.focalPx * tan(it * PI / 180) }
            sky0 = rowOf(0.0)?.let { 0.0 to it }
            sky60 = rowOf(60.0)?.let { 0.0 to it }
        } else {
            fun at(el: Double) = (el - aim.tiltDeg).takeIf { abs(it) < 85 }?.let { lens.project(el, aim.bearingDeg) }?.let { it.x to it.y }
            sky0 = at(0.0)
            sky60 = at(60.0)
        }
        g.paint = if (sky0 != null && sky60 != null && kotlin.math.hypot(sky0.first - sky60.first, sky0.second - sky60.second) > 1) {
            GradientPaint(sky0.first.toFloat(), sky0.second.toFloat(), SKY_LOW, sky60.first.toFloat(), sky60.second.toFloat(), SKY_HIGH)
        } else if (aim.tiltDeg > 30) SKY_HIGH else SKY_LOW
        g.fillRect(0, 0, w, h)

        // The layers, far to near.
        val n = skyline.profiles.size
        for (layer in scene.layers) {
            val tint = mix(FAR, NEAR, if (n == 1) 1.0 else (n - 1 - layer.index).toDouble() / (n - 1))
            val path = Path2D.Double(Path2D.WIND_EVEN_ODD)
            for (ring in layer.rings) {
                path.moveTo(ring[0], ring[1])
                for (i in 1 until ring.size / 2) path.lineTo(ring[2 * i], ring[2 * i + 1])
                path.closePath()
            }
            g.color = tint
            g.fill(path)
            scene.ground?.let { drawGround(g, it, layer.index, tint, layer.rangeM) }
            g.color = mix(tint, Color.BLACK, 0.35)
            g.stroke = BasicStroke((1 * dp).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            for (ridge in layer.ridges) {
                val p = Path2D.Double()
                p.moveTo(ridge[0], ridge[1])
                for (i in 1 until ridge.size / 2) p.lineTo(ridge[2 * i], ridge[2 * i + 1])
                g.draw(p)
            }
        }

        // The level line.
        scene.level?.let { l ->
            g.color = Color(30, 30, 30, 150)
            g.stroke = BasicStroke((1.2 * dp).toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 4f, floatArrayOf((6 * dp).toFloat(), (4 * dp).toFloat()), 0f)
            g.draw(Line2D.Double(l[0], l[1], l[2], l[3]))
        }

        // The tape.
        val tape = scene.tape
        g.color = Color(255, 255, 255, 200)
        g.fill(java.awt.geom.Rectangle2D.Double(tape.box.left, tape.box.top, tape.box.right - tape.box.left, tape.box.bottom - tape.box.top))
        g.color = Color(40, 40, 40)
        g.stroke = BasicStroke((1 * dp).toFloat())
        for (t in tape.ticks) g.draw(Line2D.Double(t.x, t.top, t.x, t.bottom))
        g.font = tapeFont
        for (l in tape.labels + listOfNotNull(tape.facing)) {
            g.drawString(l.text, l.box.left.toFloat(), l.baseline.toFloat())
            text += l.box
        }

        // The candidates' triangles, the names' leaders, triangles and plates.
        val s = 5 * dp
        g.color = Color(90, 90, 90, 170)
        for (m in scene.marks) if (!m.named) g.fill(triangle(m.x, m.y, s * 0.55))
        g.color = Color(30, 30, 30, 140)
        g.stroke = BasicStroke((1 * dp).toFloat())
        // T468: from the triangle's tip, as the phone draws it.
        for (nm in scene.names) nm.placed.leader?.let { (_, b) -> g.draw(Line2D.Double(nm.markX, nm.markY - s * 1.7, b.x, b.y)) }
        g.font = nameFont
        val fm = g.fontMetrics
        for (nm in scene.names) {
            val p = nm.placed
            val tri = triangle(nm.markX, nm.markY, s)
            if (p.label.outOfSight) {
                g.color = Color.WHITE; g.fill(tri)
                g.color = Color(25, 25, 25); g.stroke = BasicStroke((1.5 * dp).toFloat()); g.draw(tri)
            } else {
                g.color = Color(25, 25, 25); g.fill(tri)
            }
            g.color = Color(255, 255, 255, 215)
            val b = p.box
            g.fill(RoundRectangle2D.Double(b.left, b.top, b.right - b.left, b.bottom - b.top, 4 * dp, 4 * dp))
            g.color = Color(20, 20, 20)
            g.drawString(p.label.name, (p.x - fm.stringWidth(p.label.name) / 2.0).toFloat(), p.y.toFloat())
            text += b
        }

        // The zoom buttons.
        for ((i, b) in PanoramaScene.zoomButtons(width, height, dp).withIndex()) {
            g.color = Color(255, 255, 255, 220)
            g.fill(RoundRectangle2D.Double(b.left, b.top, b.right - b.left, b.bottom - b.top, 12 * dp, 12 * dp))
            g.color = Color(40, 40, 40)
            g.stroke = BasicStroke((2 * dp).toFloat())
            val cx = (b.left + b.right) / 2
            val cy = (b.top + b.bottom) / 2
            val a = 9 * dp
            g.draw(Line2D.Double(cx - a, cy, cx + a, cy))
            if (i == 0) g.draw(Line2D.Double(cx, cy - a, cx, cy + a))
        }

        // The target: ringed on the view, else its edge arrow and line.
        var arrow: OffViewArrow? = null
        if (target != null) {
            val (tn, el, az) = target
            val keep = RimBox(14 * dp, tape.box.bottom + 14 * dp, width - 14 * dp, height - 14 * dp)
            arrow = OffView.of(lens, el, az, tn, keep, follow = aim.follow)
            g.color = Color(0xB0, 0x30, 0x10)
            g.stroke = BasicStroke((2.5 * dp).toFloat())
            val a = arrow
            if (a == null) {
                lens.mark(el, az)?.let { p -> g.draw(java.awt.geom.Ellipse2D.Double(p.x - 10 * dp, p.y - 10 * dp, 20 * dp, 20 * dp)) }
            } else {
                // A filled arrowhead at the edge, pointing out of the view, and the line beside it on a plate.
                val len = 12 * dp
                val half = 8 * dp
                val tipX = a.x + a.dirX * len / 2
                val tipY = a.y + a.dirY * len / 2
                val bx = a.x - a.dirX * len / 2
                val by = a.y - a.dirY * len / 2
                val head = Path2D.Double().apply {
                    moveTo(tipX, tipY); lineTo(bx - a.dirY * half, by + a.dirX * half); lineTo(bx + a.dirY * half, by - a.dirX * half); closePath()
                }
                g.fill(head)
                val tw = fm.stringWidth(a.text).toDouble()
                val pad = 4 * dp
                val gap = 6 * dp
                val tx = when {
                    a.dirX > 0 -> a.x - len / 2 - gap - tw
                    a.dirX < 0 -> a.x + len / 2 + gap
                    else -> (a.x - tw / 2).coerceIn(pad, width - tw - pad)
                }
                val ty = when {
                    a.dirY < 0 -> a.y + len / 2 + gap + fm.ascent
                    a.dirY > 0 -> a.y - len / 2 - gap - fm.descent
                    else -> a.y + (fm.ascent - fm.descent) / 2.0
                }
                val plate = RimBox(tx - pad, ty - fm.ascent - pad / 2, tx + tw + pad, ty + fm.descent + pad / 2)
                g.color = Color(255, 255, 255, 230)
                g.fill(RoundRectangle2D.Double(plate.left, plate.top, plate.right - plate.left, plate.bottom - plate.top, 4 * dp, 4 * dp))
                g.color = Color(0xB0, 0x30, 0x10)
                g.drawString(a.text, tx.toFloat(), ty.toFloat())
                text += plate
            }
        }
        g.dispose()
        return Drawn(image, scene, text, arrow, rebuild, layout)
    }

    /**
     * T545: [quads]' spans of [layer] after its fill, unjoined (T546 joins and draws them on the phone): each class's
     * colour from [SkyGround.TABLE] laid over the layer's [tint] at its opacity, then faded toward the tint with distance
     * (a devtool ramp, 60 percent at [rangeM]; the phone's ramp is T546's).
     */
    private fun drawGround(g: Graphics2D, quads: PanoramaScene.GroundQuads, layer: Int, tint: Color, rangeM: Double) {
        val aa = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
        val c = quads.corners
        for (q in 0 until quads.count) {
            if (quads.layer[q] != layer) continue
            val span = quads.spans.spans[quads.span[q]]
            val t = SkyGround.TABLE[span.cls] ?: continue
            val base = mix(tint, Color(t.rgb), t.opacity)
            g.color = mix(base, tint, 0.6 * (span.distanceM / rangeM).coerceIn(0.0, 1.0))
            val o = 8 * q
            val p = Path2D.Double()
            p.moveTo(c[o], c[o + 1]); p.lineTo(c[o + 2], c[o + 3]); p.lineTo(c[o + 4], c[o + 5]); p.lineTo(c[o + 6], c[o + 7]); p.closePath()
            g.fill(p)
        }
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, aa)
    }

    /** T437: a peak's triangle standing on its mark ([x], [y]: the middle of its base), as the phone draws it. */
    private fun triangle(x: Double, y: Double, s: Double) = Path2D.Double().apply { moveTo(x, y - s * 1.7); lineTo(x + s, y); lineTo(x - s, y); closePath() }
}

/**
 * T545 (ADR 0087 item 9): `panorama --water`'s numbers. The record ([io.github.jasondorjeshort.dystopo.dem.GroundRecord]) of
 * the view range's sweep at [recordStep]: rises per bin, bytes a place, the record's write against the sweep's time (the
 * sweep timed alone with the record and without, twenty times each after two rounds of warming, alternating; the least
 * of each and the medians compared); the classes after the sweep
 * ([SkyGround.spans] over [TileClasses]): the lookup's ms, the tiles, the classes counted, the sea read as data and as no
 * data; the spans and the scene's build with them at the widest field of view; with `--reference`, the brute-force check
 * ([SkyGround.reference], every bin) and the water polygons in sight (a visible cell of the viewshed inside them) that no
 * span touches, by width and distance.
 */
object PanoramaWater {
    /** The step the record is kept at: 0.5 degree, or the finest when none is that fine (a wide field of view's 1 degree). */
    fun recordStep(steps: List<Double>): Double = if (steps.any { it <= 0.5 }) 0.5 else steps.min()

    /** FNV-1a over every drawn profile's angles, distances and reach (bits), samples and empty bearings: hex. */
    fun skylineHash(sweeps: List<LayeredSkyline>): String {
        var h = -0x340d631b7bdddcdbL
        fun mix(v: Long) {
            var x = v
            repeat(8) { h = (h xor (x and 0xff)) * 0x100000001b3L; x = x ushr 8 }
        }
        for (s in sweeps) for (p in s.profiles) {
            for (i in 0 until p.size) { mix(p.angleDeg[i].toRawBits()); mix(p.distanceM[i].toRawBits()); mix(p.reachedM[i].toRawBits()) }
            mix(p.samples)
            mix(p.bearingsWithoutData.toLong())
        }
        return java.lang.Long.toHexString(h)
    }

    /** The fixed part of a bin's tolerance against the reference, degrees ([SkyGround.agree] adds two record steps a span). */
    const val TOLERANCE_DEG = 0.01

    fun report(
        terrain: Terrain, plan: io.github.jasondorjeshort.dystopo.dem.ViewshedPlan, lat: Double, lon: Double, rangeM: Double, eye: Double,
        recordStep: Double, ground: io.github.jasondorjeshort.dystopo.dem.GroundRecord, spans: SkyGround.Spans, classes: TileClasses,
        source: String?, reference: Boolean, noRefine: Boolean,
        drawn: PanoramaRender.Drawn, skyline: LayeredSkyline, ranked: List<HorizonLabels.Scored>, w: Double, h: Double, dp: Double,
    ): Map<String, Any?> {
        // The record's write: the view range's sweep alone, without and with the record.
        val plain = ArrayList<Double>()
        val kept = ArrayList<Double>()
        repeat(22) { k ->
            for (rec in if (k % 2 == 0) listOf(false, true) else listOf(true, false)) {
                val t0 = System.nanoTime()
                Horizon.sweep(terrain, lat, lon, recordStep, rangeM, eye, refine = !noRefine, record = rec)
                val ms = (System.nanoTime() - t0) / 1e6
                if (k > 1) (if (rec) kept else plain) += ms // the first two rounds warm up
            }
        }
        val plainMs = plain.min()
        val keptMs = kept.min()
        val bins = ground.bins
        val lookups = classes.lookups
        val withoutTile = classes.lookupsWithoutTile
        val covered = if (lookups == 0L) 0.0 else 1 - withoutTile.toDouble() / lookups
        val touched = classes.shapes.filter { it.cls.water && it.hits > 0 }.toSet()
        val tilesJson = linkedMapOf(
            "read" to classes.tilesRead, "missing" to classes.tilesMissing, "bytes" to classes.bytesRead, "readMs" to r1(classes.readMs), "decodeMs" to r1(classes.decodeMs),
            "bands" to classes.bands().map { (z, to) -> linkedMapOf("zoom" to z, "toKm" to r1(to / 1000)) },
        )
        // At the widest field of view, facing the most spans (the bearing whose 100 degrees hold most of them).
        val facing = (0 until 72).maxByOrNull { k -> spans.spans.count { s -> abs(((s.bin * spans.stepDeg - k * 5.0 + 540) % 360) - 180) <= 50 } }?.let { it * 5.0 }
            ?: drawn.scene.aim.bearingDeg
        val tiltAt = spans.spans.map { (it.lowDeg + it.highDeg) / 2 }.sorted().let { if (it.isEmpty()) drawn.scene.aim.tiltDeg else it[it.size / 2] }
        val wide = wideFov(facing, tiltAt, skyline, ranked, spans, w, h, dp)
        val out = linkedMapOf<String, Any?>(
            "classes" to if (classes.landCover) "all" else "water",
            "source" to source,
            "coverage" to linkedMapOf(
                "lookups" to lookups, "withoutTile" to withoutTile, "covered" to r3(covered),
                "note" to when {
                    source == null -> "no class source: no pack here and no --peaks-online, so no water is drawn"
                    covered == 0.0 -> "no class source covers this area: $source holds no tile where the rises fall"
                    covered < 0.999 -> "$source covers part of the view: ${r1((1 - covered) * 100)} percent of the lookups had no tile (read as land)"
                    else -> null
                },
            ),
            "record" to linkedMapOf(
                "stepDeg" to recordStep, "rangeKm" to rangeM / 1000, "bins" to bins, "rises" to ground.totalRises,
                "risesPerBinMean" to r1(ground.totalRises.toDouble() / bins), "risesPerBinMax" to ground.maxRises,
                "candidates" to ground.totalCandidates, "bytes" to ground.bytes,
            ),
            "recordWrite" to linkedMapOf(
                "sweepMs" to r1(plainMs), "withRecordMs" to r1(keptMs), "overheadPercent" to r1((keptMs - plainMs) / plainMs * 100),
                "medianMs" to linkedMapOf("sweep" to r1(plain.sorted()[plain.size / 2]), "withRecord" to r1(kept.sorted()[kept.size / 2])),
                "medianOverheadPercent" to r1((kept.sorted()[kept.size / 2] - plain.sorted()[plain.size / 2]) / plain.sorted()[plain.size / 2] * 100),
            ),
            // The lookups and the merge: with the tiles' first reads and decoding inside, and without them (ADR 0087's 300 ms line).
            "lookupMs" to r1(spans.lookupMs), "lookupMsAfterRead" to r1(spans.lookupMs - classes.readMs - classes.decodeMs), "tiles" to tilesJson,
            "risesByClass" to spans.risesByClass.entries.sortedBy { it.key.ordinal }.associate { it.key.key to it.value },
            "featureClasses" to classes.featureClasses,
            "risesHidden" to spans.risesHidden, "candidatesMerged" to spans.candidatesMerged, "candidatesDropped" to spans.candidatesDropped,
            // T546: any water since the sample before (ADR 0087, Deferred): the lookups made and the rises they made water.
            "along" to linkedMapOf("lookups" to spans.alongLookups, "risesMadeWater" to spans.alongHits, "skippedHidden" to spans.alongSkippedHidden),
            // T623: water above the eye is land: the rises dropped, those whose water was cut below its far bank, the highest water drawn.
            "aboveEye" to linkedMapOf(
                "toleranceM" to SkyGround.EYE_TOLERANCE_M, "dropped" to spans.aboveEye, "cut" to spans.alongCut,
                "byHeightM" to SkyGround.EYE_HEIGHT_EDGES_M.let { e ->
                    (0..e.size).associate { k -> (if (k == 0) "<=0" else if (k == e.size) ">${e[k - 1]}" else "${e[k - 1]}-${e[k]}") to spans.waterByHeightOverEye[k] }
                },
                "spansOverLevel" to spans.spans.count { it.cls.water && it.highDeg > 0 },
                "highestDeg" to spans.spans.filter { it.cls.water }.maxOfOrNull { it.highDeg }?.let(::r3),
            ),
            "sea" to linkedMapOf(
                "oceanRises" to spans.oceanRises, "at0m" to spans.oceanRisesAt0, "noDataMerged" to spans.oceanCandidates,
                "dataShare" to spans.oceanDataShare?.let(::r3),
                // T551: ocean only within the tolerance of 0 m; the ocean rises by their ground's distance from 0 m.
                "toleranceM" to SkyGround.SEA_LEVEL_TOLERANCE_M, "aboveTolerance" to spans.oceanAboveTolerance,
                "byHeightM" to SkyGround.OCEAN_HEIGHT_EDGES_M.let { e ->
                    (0..e.size).associate { k -> (if (k == 0) "<${e[0].toInt()}" else if (k == e.size) ">=${e[k - 1].toInt()}" else "${e[k - 1].toInt()}-${e[k].toInt()}") to spans.oceanByHeight[k] }
                },
            ),
            "spans" to spans.spans.size,
            // T604: the bearings whose water runs from straight down (the observer in or over water).
            "straightDown" to spans.spans.filter { it.cls.water && it.lowDeg <= -90.0 }.distinctBy { it.bin }.size,
            "spansByClass" to spans.spans.groupingBy { it.cls.key }.eachCount(),
            "farthestKmByClass" to spans.spans.groupBy { it.cls.key }.mapValues { (_, l) -> r1(l.maxOf { it.farM } / 1000) },
            "nearestKmByClass" to spans.spans.groupBy { it.cls.key }.mapValues { (_, l) -> r1(l.minOf { it.distanceM } / 1000) },
            "scene" to linkedMapOf("quads" to (drawn.scene.ground?.count ?: 0), "wideFov" to wide),
            // The nearest spans of each class (bearing, angles, distances), for picking frames.
            "each" to spans.spans.groupBy { it.cls }.flatMap { (_, l) -> l.sortedBy { it.distanceM }.take(15) }.map { x ->
                linkedMapOf("bearingDeg" to x.bin * ground.stepDeg, "cls" to x.cls.key, "lowDeg" to r3(x.lowDeg), "highDeg" to r3(x.highDeg),
                    "km" to r2(x.distanceM / 1000), "farKm" to r2(x.farM / 1000))
            },
        )
        if (reference) {
            val all = IntArray(bins) { it }
            val ref = SkyGround.reference(terrain, ground, rangeM, all, classes)
            val a = SkyGround.agree(spans, ref, all, WebMercator.metersPerPixel(lat, terrain.zoom, terrain.tileSize), TOLERANCE_DEG)
            fun spanJson(x: SkyGround.Span) = linkedMapOf("bearingDeg" to x.bin * ground.stepDeg, "cls" to x.cls.key, "lowDeg" to r3(x.lowDeg), "highDeg" to r3(x.highDeg), "km" to r2(x.distanceM / 1000), "farKm" to r2(x.farM / 1000))
            out["reference"] = linkedMapOf(
                "bins" to a.bins, "growth" to SkyGround.REFERENCE_GROWTH, "ms" to r1(ref.lookupMs), "spans" to ref.spans.size,
                "referenceDeg" to r3(a.referenceDeg), "spansDeg" to r3(a.spansDeg), "sameDeg" to r3(a.sameDeg), "share" to r3(a.share),
                "tolerance" to "a bin agrees when the angle held differently is at most ${a.fixedDeg} degree plus, at each edge of each reference span, the angle the reference rises through within one record step (2 percent of the distance, at least a cell of the finest layer) either side",
                "binsOff" to a.binsOff, "binsWithClassReferenceOnly" to a.binsWithClassReferenceOnly,
                "binsWithClassSpansOnly" to a.binsWithClassSpansOnly,
                "offBins" to a.offBins.take(10).map { b -> linkedMapOf("bearingDeg" to b * ground.stepDeg,
                    "spans" to spans.spans.filter { it.bin == b }.map(::spanJson), "reference" to ref.spans.filter { it.bin == b }.map(::spanJson)) },
                "sea" to linkedMapOf("oceanRises" to ref.oceanRises, "at0m" to ref.oceanRisesAt0, "noData" to ref.oceanCandidates, "dataShare" to ref.oceanDataShare?.let(::r3)),
            )
            out["untouched"] = untouched(terrain, plan, eye, classes, touched)
        }
        return out
    }

    /** The scene built at the widest field of view with the spans and without (30 builds each, the layout left out). */
    private fun wideFov(
        bearing: Double, tilt: Double, skyline: LayeredSkyline, ranked: List<HorizonLabels.Scored>, spans: SkyGround.Spans, w: Double, h: Double, dp: Double,
    ): Map<String, Any?> {
        val g = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB).createGraphics()
        val text = PanoramaRender.text(g.getFontMetrics(RenderFonts.regular(PanoramaRender.NAME_DP * dp)))
        val tape = PanoramaRender.text(g.getFontMetrics(RenderFonts.regular(PanoramaRender.TAPE_TEXT_DP * dp)))
        g.dispose()
        val aim = PanoramaAim(bearing, tilt.coerceIn(PanoramaAim.MIN_TILT_DEG, PanoramaAim.MAX_TILT_DEG), PanoramaAim.MAX_FOV_DEG)
        var quads = 0
        fun ms(with: Boolean): Double {
            val t0 = System.nanoTime()
            repeat(30) { quads = PanoramaScene.build(aim, w, h, dp, skyline, ranked, text, tape, ground = if (with) spans else null).ground?.count ?: quads }
            return (System.nanoTime() - t0) / 1e6 / 30
        }
        repeat(2) { ms(false); ms(true) } // warming
        val without = (0 until 3).minOf { ms(false) }
        val with = (0 until 3).minOf { ms(true) }
        return linkedMapOf(
            "fovDeg" to aim.fovDeg, "bearingDeg" to aim.bearingDeg, "tiltDeg" to r2(aim.tiltDeg), "quads" to quads,
            "frameMs" to r2(with), "frameMsWithout" to r2(without), "spansMs" to r2(with - without),
        )
    }

    /**
     * The water shapes (per tile, at the zoom their distance reads) with a visible viewshed cell inside them, and those no
     * rise looked up ([touched]): counts by the shape's smaller side and by its nearest visible cell's distance.
     */
    private fun untouched(
        terrain: Terrain, plan: io.github.jasondorjeshort.dystopo.dem.ViewshedPlan, eye: Double, classes: TileClasses,
        touched: Set<TileClasses.Shape>,
    ): Map<String, Any?> {
        val t0 = System.nanoTime()
        val v = Viewshed.compute(terrain, plan, eye)
        val seen = HashMap<TileClasses.Shape, Double>()
        // T546: each shape's visible cells and the bearing of its nearest one (the untouched ones listed, nearest first).
        val cells = HashMap<TileClasses.Shape, Int>()
        val bearing = HashMap<TileClasses.Shape, Double>()
        val x0 = WebMercator.lonToX(v.lon, 0)
        val y0 = WebMercator.latToY(v.lat, 0)
        for (level in v.levels) {
            val win = level.window
            val world = (1L shl win.zoom).toDouble() * win.tileSize
            for (j in 0 until win.height) for (i in 0 until win.width) {
                if (level.cells[j * win.width + i] != Viewshed.VISIBLE || !level.owns(i, j)) continue
                val d = level.distanceM(i, j)
                val wx = (win.x0 + i + 0.5) / world
                val wy = (win.y0 + j + 0.5) / world
                val s = classes.shapeAt(wx, wy, d) ?: continue
                if (!s.cls.water) continue
                cells[s] = (cells[s] ?: 0) + 1
                val prev = seen[s]
                if (prev == null || d < prev) {
                    seen[s] = d
                    bearing[s] = (Math.toDegrees(kotlin.math.atan2(wx - x0, -(wy - y0))) + 360) % 360
                }
            }
        }
        val widths = listOf(100.0 to "under100m", 600.0 to "100to600m", 2000.0 to "600to2000m", Double.POSITIVE_INFINITY to "over2000m")
        val dists = listOf(10_000.0 to "to10km", 30_000.0 to "10to30km", Double.POSITIVE_INFINITY to "past30km")
        fun bucket(list: List<Pair<Double, String>>, x: Double) = list.first { x < it.first }.second
        fun table(key: (Map.Entry<TileClasses.Shape, Double>) -> String) = seen.entries.groupBy(key).mapValues { (_, l) ->
            linkedMapOf("inSight" to l.size, "untouched" to l.count { it.key !in touched })
        }
        val near = seen.entries.filter { it.value <= 30_000.0 }
        return linkedMapOf(
            "inSight" to seen.size, "untouched" to seen.keys.count { it !in touched },
            "to30km" to linkedMapOf("inSight" to near.size, "untouched" to near.count { it.key !in touched },
                "untouchedShare" to near.takeIf { it.isNotEmpty() }?.let { n -> r3(n.count { it.key !in touched }.toDouble() / n.size) }),
            "byWidth" to table { bucket(widths, it.key.minSideM(v.lat)) },
            "byDistance" to table { bucket(dists, it.value) },
            "viewshedVisibleKm2" to r1(v.visibleKm2), "ms" to (System.nanoTime() - t0) / 1_000_000,
            // T546: the untouched shapes within 30 km, nearest first (bearing and distance of the nearest visible cell, its
            // smaller side, the visible cells inside it, the zoom it was read at).
            "untouchedTo30km" to near.filter { it.key !in touched }.sortedBy { it.value }.take(20).map { (sh, d) ->
                linkedMapOf("bearingDeg" to r1(bearing[sh] ?: 0.0), "km" to r2(d / 1000), "minSideM" to sh.minSideM(v.lat).roundToInt(),
                    "visibleCells" to cells[sh], "zoom" to sh.z, "cls" to sh.cls.key)
            },
            "note" to "shapes are polygons cut per tile at the zoom their distance reads; in sight: a visible viewshed cell centre inside",
        )
    }

    private fun r3(d: Double) = (d * 1000).roundToLong() / 1000.0
}
