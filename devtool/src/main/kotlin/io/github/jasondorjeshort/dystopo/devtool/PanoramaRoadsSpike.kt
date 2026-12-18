package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.RayMarch
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.horizon.HorizonLabels
import io.github.jasondorjeshort.dystopo.horizon.LayeredSkyline
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import io.github.jasondorjeshort.dystopo.horizon.PanoramaSweep
import io.github.jasondorjeshort.dystopo.horizon.PeakRim
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import io.github.jasondorjeshort.dystopo.server.*
import io.github.jasondorjeshort.dystopo.dem.Peak
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * T420's measurement spike (proposal 0080, the map draped over the land in the Panorama): roads of the public
 * OpenMapTiles-schema source drawn over the Panorama's terrain, hidden where the land hides them. Reads the `transportation`
 * lines of the classes asked for at one zoom per distance band (`--bands z:km,...`, default 12 to 10 km, 10 to 30 km, 8 to
 * the range), cuts them to their band, densifies them, stands each vertex on the terrain the Panorama sweeps, and tests it
 * two ways: against the viewshed raster ([Viewshed.compute], one sweep per place) and by one ray per vertex
 * ([RayMarch.maxTangent], as a peak is tested). Reports the tiles and bytes per zoom, the vertices, the cost of each test,
 * the two tests' agreement, a frame's projection cost, and with `--compare-zoom` (default 7, layer B's zoom) how far the
 * coarse zoom's lines lie from the bands' (metres and degrees at their distance). Draws the panorama with the roads
 * (visible solid, by class) into a PNG. A spike: the build task makes its own pure code in `shared`.
 */
class PanoramaRoadsSpikeCommand : CliktCommand(name = "panorama-roads") {
    override fun help(context: Context) =
        "Spike (T420): the roads of the public map source draped over the Panorama's terrain, hidden where the land hides them; " +
            "tiles, vertices, the occlusion tests' cost and agreement, a frame's projection cost and the coarse zoom's error (JSON), the view (PNG)."

    private val from by option("--from", help = "lat,lon of the observer").default("46.786,-121.735")
    private val name by option("--name", help = "Short name for the output file").default("paradise")
    private val bearing by option("--bearing", help = "Bearing at the view's centre, degrees true").double().default(180.0)
    private val fov by option("--fov", help = "Field of view across, degrees").double().default(60.0)
    private val tiltOpt by option("--tilt", help = "Tilt, degrees (default the opening's)").double()
    private val width by option("--width").int().default(1080)
    private val height by option("--height").int().default(810)
    private val dp by option("--dp").double().default(2.625)
    private val rangeKm by option("--range-km").double().default(100.0)
    private val source by option("--source").choice(*ElevationSource.ids.toTypedArray()).default("best")
    private val dem by option("--dem", help = "DEM pack instead of --source").file(mustExist = true, canBeDir = false)
    private val pack by option("--pack", help = "Outdoors pack for peak names").file(mustExist = true, canBeDir = false)
    private val bandsOpt by option("--bands", help = "zoom:km,... ascending km (default 12:10,10:30,8:<range>; `names`: the zooms and bands the Panorama's names read already reads, Viewshed.readPeaks)")
    private val classesOpt by option("--classes", help = "transportation classes (default motorway,trunk,primary)").default("motorway,trunk,primary")
    private val compareZoom by option("--compare-zoom", help = "Zoom whose lines are compared with the bands' (0: none)").int().default(7)
    private val summitM by option("--summit-m", help = "Move the observer to the highest ground within this many metres (0: stay)").double().default(0.0)
    private val polar by option("--polar", help = "Also test against N skylines at ranges spaced geometrically from 1 km (the polar table emulated; 0: none)").int().default(0)
    private val out by option("--out").file()

    private class Line(val cls: String, val lat: DoubleArray, val lon: DoubleArray)

    override fun run() {
        val (lat0, lon0) = from.split(",").map { it.trim().toDouble() }.let { it[0] to it[1] }
        val rangeM = rangeKm * 1000
        if (rangeM > Viewshed.MAX_RANGE_M) throw UsageError("--range-km at most 100")
        val bandSpec = if (bandsOpt == "names") {
            val pz = Viewshed.peakZoom(lat0, rangeM)
            (maxOf(pz, 12) downTo pz).joinToString(",") { z -> "$z:${(if (z == pz) rangeM else minOf(rangeM, Viewshed.peakBandM(lat0, z))) / 1000}" }
        } else bandsOpt ?: "12:10,10:30,8:$rangeKm"
        val bands = bandSpec.split(",").map { s -> s.split(":").let { it[0].trim().toInt() to it[1].trim().toDouble() * 1000 } }
        val classes = classesOpt.split(",").map { it.trim() }.toSet()
        val timings = Timings()
        val w = width.toDouble()
        val h = height.toDouble()

        // The terrain and the skylines, as the Panorama reads and sweeps them.
        val plan0 = Viewshed.plan(lat0, lon0, rangeM)
        val read: (MercatorWindow) -> ElevationGrid = dem?.let { f ->
            val reader = PmtilesReader.open(FileRangeSource(f), Gzip.decompressors)
            val hd = reader.header
            val pyramid = io.github.jasondorjeshort.dystopo.tiles.DemPyramid(hd.minZoom, hd.maxZoom,
                io.github.jasondorjeshort.dystopo.png.TerrariumPngDecoder(ZlibInflate.decompressor, imageIoDecoder), cacheTiles = 512) { z, x, y ->
                synchronized(reader) { reader.tile(z, x, y) }
            }
            ({ win: MercatorWindow -> pyramid.window(win.zoom, win.x0, win.y0, win.width, win.height) })
        } ?: ElevationSource.byId(source).let { src -> { win: MercatorWindow -> src.fetch(win).grid } }
        val terrain0 = timings.time("terrain.read") { Viewshed.terrain(plan0, read) }
        var lat = lat0
        var lon = lon0
        if (summitM > 0) {
            var best = terrain0.elevationAt(lat0, lon0)
            val n = (summitM / 5).toInt()
            for (i in -n..n) for (j in -n..n) {
                val la = lat0 + i * 5 / 111_320.0
                val lo = lon0 + j * 5 / (111_320.0 * cos(lat0 * PI / 180))
                val e = terrain0.elevationAt(la, lo)
                if (e > best) { best = e; lat = la; lon = lo }
            }
        }
        val plan = if (lat == lat0 && lon == lon0) plan0 else Viewshed.plan(lat, lon, rangeM)
        val terrain = if (plan === plan0) terrain0 else timings.time("terrain.reread") { Viewshed.terrain(plan, read) }
        val steps = PanoramaSweep.steps(fov, w)
        val skyline = timings.time("skyline.sweep") { LayeredSkyline.sweep(terrain, lat, lon, LayeredSkyline.ranges(rangeM), steps.last(), Viewshed.EYE_HEIGHT_M) }

        // The roads: one zoom per band, each line cut to its band's ring.
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        val tileStats = linkedMapOf<String, Any?>()
        var fetched = 0
        var fetchedBytes = 0L
        fun linesAt(z: Int, innerM: Double, outerM: Double, keep: Set<String>, key: String): List<Line> {
            val ids = tilesOver(lat, lon, outerM, z)
            var bytes = 0L
            var features = 0
            val lines = ArrayList<Line>()
            val t0 = System.nanoTime()
            var decodeNs = 0L
            for ((x, y) in ids) {
                val tile = live.openFreeMap(z, x, y)
                if (!tile.cached) { fetched++; fetchedBytes += tile.bytes.size }
                bytes += tile.bytes.size
                if (tile.bytes.isEmpty()) continue
                val d0 = System.nanoTime()
                val vt = MvtDecoder.decode(LayerFilter.filter(tile.bytes, setOf("transportation")))
                for (layer in vt.layers) {
                    if (layer.name != "transportation") continue
                    for (f in layer.features) {
                        val cls = (f.properties["class"] as? Value.StringValue)?.value ?: continue
                        if (cls !in keep) continue
                        if ((f.properties["brunnel"] as? Value.StringValue)?.value == "tunnel") continue
                        val g = f.geometry as? Geometry.Lines ?: continue
                        features++
                        for (pts in g.lines) {
                            val la = DoubleArray(pts.size) { WebMercator.yToLat(y + pts[it].y.toDouble() / layer.extent, z) }
                            val lo = DoubleArray(pts.size) { WebMercator.xToLon(x + pts[it].x.toDouble() / layer.extent, z) }
                            lines += Line(cls, la, lo)
                        }
                    }
                }
                decodeNs += System.nanoTime() - d0
            }
            tileStats[key] = linkedMapOf("zoom" to z, "innerKm" to innerM / 1000, "outerKm" to outerM / 1000, "tiles" to ids.size, "bytes" to bytes,
                "features" to features, "lines" to lines.size, "decodeMs" to decodeNs / 1_000_000, "readMs" to (System.nanoTime() - t0) / 1_000_000)
            return lines
        }

        class Vtx(val lat: Double, val lon: Double, val d: Double, val az: Double, val cls: String, val run: Int, val band: Int, val seq: Int) {
            var eleM = Double.NaN
            var elDeg = Double.NaN
            var cellM = 0.0
            var byRaster: Byte = 0
            var byRay = false
            var tb = 0.0
        }

        val verts = ArrayList<Vtx>()
        var runId = 0
        var bandIn = 0.0
        val bandLines = ArrayList<Line>()
        timings.time("roads.read") {
            bands.forEachIndexed { bi, (z, outerM) ->
                val ls = linesAt(z, bandIn, outerM, classes, "band$bi")
                bandLines += ls
                for (l in ls) {
                    runId++
                    densify(l, lat, lon) { la, lo, d, az ->
                        if (d < bandIn || d > outerM) runId++ else verts += Vtx(la, lo, d, az, l.cls, runId, bi, verts.size)
                    }
                }
                bandIn = outerM
            }
        }

        // Stand each vertex on the terrain.
        val refMpp = WebMercator.metersPerPixel(lat, terrain.zoom, terrain.tileSize)
        val ground = terrain.elevationAt(lat, lon)
        val eye = ground + Viewshed.EYE_HEIGHT_M
        timings.time("roads.stand") {
            for (v in verts) {
                v.eleM = terrain.sample(terrain.gx(v.lon), terrain.gy(v.lat), v.d / refMpp).let { if (it == Terrain.OUTSIDE) Double.NaN else it }
                v.cellM = terrain.cellPx(v.d / refMpp) * refMpp
                v.elDeg = atan((v.eleM + ROAD_HEIGHT_M - Horizon.dropM(v.d) - eye) / v.d) * 180 / PI
            }
        }
        val standing = verts.filter { !it.eleM.isNaN() }

        // Test 1: the viewshed raster (one sweep per place), each vertex's cell.
        val shed = timings.time("occlusion.viewshed.compute") { Viewshed.compute(terrain, plan) }
        timings.time("occlusion.viewshed.lookup") { for (v in standing) v.byRaster = shed.stateAt(v.lat, v.lon) }
        // Test 2: one ray per vertex, as a peak is tested (the last cells left out so the road's own slope does not hide it).
        val march = RayMarch(terrain, rangeM, Horizon.STEP_GROWTH, refine = true) // as the skylines are swept, so the two agree
        val gx = terrain.gx(lon)
        val gy = terrain.gy(lat)
        timings.time("occlusion.rays") {
            for (v in standing) {
                val stopAt = v.d - max(2 * v.cellM, v.d * 0.005)
                val b = v.az * PI / 180
                val tb = if (stopAt > refMpp) march.maxTangent(gx, gy, eye, sin(b), cos(b), 1 / refMpp, refMpp, rangeM = stopAt) else Double.NEGATIVE_INFINITY
                val tp = (v.eleM + ROAD_HEIGHT_M - Horizon.dropM(v.d) - eye) / v.d
                v.tb = tb
                v.byRay = tp + (v.cellM / 2) / v.d >= tb
            }
        }
        // Test 3 (emulated): a table of the running highest angle per bearing bin at N ranges, as the sweep could keep it.
        val polarReport = if (polar > 1) {
            val ranges = (0 until polar).map { 1000.0 * Math.pow(rangeM / 1000.0, it / (polar - 1.0)) }
            val table = timings.time("polar.sweeps") { LayeredSkyline.sweep(terrain, lat, lon, ranges, steps.last(), Viewshed.EYE_HEIGHT_M) }
            var vis = 0
            var agreeRay = 0
            timings.time("polar.lookup") {
                for (v in standing) {
                    val k = ranges.indexOfLast { it <= v.d - max(2 * v.cellM, v.d * 0.005) }
                    val p = if (k < 0) null else table.profiles[k]
                    val sky = p?.let { maxOf(it.angleAt(v.az - p.stepDeg / 2), it.angleAt(v.az + p.stepDeg / 2)) } ?: -90.0
                    val ok = v.elDeg + atan((v.cellM / 2) / v.d) * 180 / PI >= sky
                    if (ok) vis++
                    if (ok == v.byRay) agreeRay++
                }
            }
            // The bracket: a vertex below the row short of it is hidden for certain, one at or above the first row past it
            // visible for certain (that row's extra ground lies beyond the vertex); only the rest are decided by the ray.
            var certainHidden = 0
            var certainVisible = 0
            var ambiguous = 0
            var bracketWrong = 0
            val amb = ArrayList<Vtx>()
            val bracketNs = run {
                val t0 = System.nanoTime()
                for (v in standing) {
                    val margin = max(2 * v.cellM, v.d * 0.005)
                    val kb = ranges.indexOfLast { it <= v.d - margin }
                    val ka = ranges.indexOfFirst { it >= v.d }
                    val el = v.elDeg + atan((v.cellM / 2) / v.d) * 180 / PI
                    fun bins(k: Int) = table.profiles[k].let { p -> p.angleAt(v.az - p.stepDeg / 2) to p.angleAt(v.az + p.stepDeg / 2) }
                    val hidden = kb >= 0 && bins(kb).let { (a, b) -> el < minOf(a, b) }
                    val visible = !hidden && ka >= 0 && bins(ka).let { (a, b) -> el >= maxOf(a, b) }
                    when {
                        hidden -> { certainHidden++; if (v.byRay) bracketWrong++ }
                        visible -> { certainVisible++; if (!v.byRay) bracketWrong++ }
                        else -> { ambiguous++; amb += v }
                    }
                }
                System.nanoTime() - t0
            }
            val ambiguousRayMs = run {
                val m = RayMarch(terrain, rangeM, Horizon.STEP_GROWTH, refine = true)
                val t0 = System.nanoTime()
                for (v in amb) {
                    val stopAt = v.d - max(2 * v.cellM, v.d * 0.005)
                    val b = v.az * PI / 180
                    if (stopAt > refMpp) m.maxTangent(gx, gy, eye, sin(b), cos(b), 1 / refMpp, refMpp, rangeM = stopAt)
                }
                (System.nanoTime() - t0) / 1e6
            }
            linkedMapOf("ranges" to polar, "stepDeg" to steps.last(), "visible" to vis, "agreeWithRay" to agreeRay,
                "bracket" to linkedMapOf("certainHidden" to certainHidden, "certainVisible" to certainVisible, "ambiguous" to ambiguous,
                    "ambiguousPct" to if (standing.isEmpty()) null else r1(100.0 * ambiguous / standing.size),
                    "certainAgainstRay" to bracketWrong, "lookupMs" to r1(bracketNs / 1e6), "ambiguousRayMs" to r1(ambiguousRayMs)),
                "agreePct" to if (standing.isEmpty()) null else r1(100.0 * agreeRay / standing.size),
                "tableBytes" to polar.toLong() * table.profiles.first().size * 4)
        } else null
        val rasterVisible = standing.count { it.byRaster == Viewshed.VISIBLE }
        val rayVisible = standing.count { it.byRay }
        val agree = standing.count { (it.byRaster == Viewshed.VISIBLE) == it.byRay }

        // The view: the Panorama's own drawing, then the roads on it.
        val found: List<Peak> = pack?.let { f ->
            val reader = PmtilesReader.open(FileRangeSource(f), Gzip.decompressors)
            val z = minOf(Viewshed.peakZoom(lat, rangeM), reader.header.maxZoom)
            Viewshed.readPeaks({ tz, tx, ty -> synchronized(reader) { reader.tile(tz, tx, ty) } }, lat, lon, rangeM, z)
        } ?: emptyList()
        val ranked = io.github.jasondorjeshort.dystopo.horizon.SkyNames.rank(PeakRim.labels(PanoramaRender.peakViews(terrain, skyline, found)))
        val opening = PanoramaAim.opening(w, h, bearing, fov)
        val aim = PanoramaAim(opening.bearingDeg, tiltOpt ?: opening.tiltDeg, fov)
        val drawn = PanoramaRender.draw(aim, w, h, dp, skyline, ranked)
        val lens = drawn.scene.lens
        val shown = standing.filter { it.byRay }
        // A frame's cost: project every visible vertex through the lens (what a drag does per frame), the mean of 30.
        repeat(5) { for (v in shown) lens.project(v.elDeg, v.az) }
        val p0 = System.nanoTime()
        var onView = 0
        repeat(30) { onView = 0; for (v in shown) { val p = lens.project(v.elDeg, v.az); if (p != null && lens.onView(p)) onView++ } }
        val projectMs = (System.nanoTime() - p0) / 1e6 / 30
        val g = drawn.image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val d0 = System.nanoTime()
        var segments = 0
        for ((_, run) in shown.groupBy { it.run }) {
            if (run.size < 2) continue
            for (k in 0 until run.size - 1) {
                val a = run[k]
                val b = run[k + 1]
                if (b.seq != a.seq + 1) continue // a hidden stretch between: not joined
                val pa = lens.project(a.elDeg, a.az) ?: continue
                val pb = lens.project(b.elDeg, b.az) ?: continue
                if (!lens.onView(pa) && !lens.onView(pb)) continue
                val wpx = (dp * widthDp(a.cls, a.d)).toFloat()
                g.stroke = BasicStroke(wpx, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.color = colour(a.cls, a.d, rangeM)
                g.draw(Path2D.Double().apply { moveTo(pa.x, pa.y); lineTo(pb.x, pb.y) })
                segments++
            }
        }
        val drawMs = (System.nanoTime() - d0) / 1e6
        g.dispose()
        val outFile = out ?: File("out/$name-panorama-roads-b${aim.bearingDeg.roundToInt()}.png")
        outFile.absoluteFile.parentFile.mkdirs()
        ImageIO.write(drawn.image, "png", outFile)

        // The coarse zoom against the bands (layer B's geometry is the z7 lines of the same classes).
        val compare = if (compareZoom > 0) timings.time("compare") {
            val coarse = linesAt(compareZoom, 0.0, rangeM, classes, "compare")
            val idx = SegIndex(bandLines, lat, lon)
            val errs = ArrayList<DoubleArray>() // metres, degrees, distance
            for (l in coarse) densify(l, lat, lon) { la, lo, d, _ ->
                if (d in 1000.0..rangeM) {
                    val m = idx.nearestM(la, lo)
                    if (m < 2000) errs += doubleArrayOf(m, m / d * 180 / PI, d)
                }
            }
            fun pct(xs: List<Double>, p: Double) = xs.sorted().let { if (it.isEmpty()) null else r1(it[((it.size - 1) * p).roundToInt()]) }
            val byBand = listOf(0.0 to 10_000.0, 10_000.0 to 30_000.0, 30_000.0 to rangeM).associate { (a, b) ->
                val e = errs.filter { it[2] in a..b }
                "${(a / 1000).roundToInt()}-${(b / 1000).roundToInt()}km" to linkedMapOf("n" to e.size,
                    "medianM" to pct(e.map { it[0] }, 0.5), "p95M" to pct(e.map { it[0] }, 0.95),
                    "medianDeg" to pct(e.map { it[1] * 10 }, 0.5)?.let { it / 10 }, "p95Deg" to pct(e.map { it[1] * 10 }, 0.95)?.let { it / 10 })
            }
            linkedMapOf("zoom" to compareZoom, "vertices" to errs.size, "byDistance" to byBand)
        } else null

        val byBand = bands.indices.associate { bi ->
            val vs = standing.filter { it.band == bi }
            "band$bi" to linkedMapOf("vertices" to vs.size, "visibleByRay" to vs.count { it.byRay }, "visibleByRaster" to vs.count { it.byRaster == Viewshed.VISIBLE },
                "agree" to vs.count { (it.byRaster == Viewshed.VISIBLE) == it.byRay })
        }
        val report = linkedMapOf<String, Any?>(
            "command" to "panorama-roads", "spike" to "T420", "from" to listOf(lat, lon), "rangeKm" to rangeKm, "classes" to classes.sorted(),
            "bands" to bands.map { listOf(it.first, it.second / 1000) }, "aim" to listOf(r1(aim.bearingDeg), r1(aim.tiltDeg), aim.fovDeg),
            "groundM" to r1(ground), "tiles" to tileStats, "fetched" to fetched, "fetchedBytes" to fetchedBytes,
            "vertices" to verts.size, "standing" to standing.size, "byBand" to byBand,
            "occlusion" to linkedMapOf(
                "visibleByRaster" to rasterVisible, "visibleByRay" to rayVisible, "agree" to agree,
                "agreePct" to if (standing.isEmpty()) null else r1(100.0 * agree / standing.size),
                "viewshedRays" to shed.rays, "viewshedSamples" to shed.samples, "raySteps" to march.steps,
                "rayUsPerVertex" to if (standing.isEmpty()) null else r1((timings.ms["occlusion.rays"] ?: 0) * 1000.0 / standing.size),
            ),
            "frame" to linkedMapOf("visibleVertices" to shown.size, "onView" to onView, "projectMs" to r2(projectMs), "segmentsDrawn" to segments, "java2dDrawMs" to r1(drawMs)),
            "compare" to compare,
            "polar" to polarReport,
            "visibleSample" to shown.filterIndexed { i, _ -> i % maxOf(1, shown.size / 12) == 0 }.map { v ->
                linkedMapOf("dKm" to r1(v.d / 1000), "az" to r1(v.az), "elDeg" to r2(v.elDeg), "eleM" to v.eleM.roundToInt(), "cls" to v.cls,
                    "sky" to skyline.profiles.map { r2(it.angleAt(v.az)) }, "raster" to v.byRaster.toInt(), "cellM" to r1(v.cellM), "tbDeg" to r2(atan(v.tb) * 180 / PI))
            },
            "terrainLayers" to terrain.layers.map { l -> linkedMapOf("zoom" to l.window.zoom, "cells" to l.window.width.toLong() * l.window.height) },
            "skylineSteps" to steps, "output" to outFile.path, "timingsMs" to timings.ms,
        )
        echo(Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    /** The vertices of [l] every [spacing] metres or so (finer near, coarser far), with distance and bearing from the observer. */
    private fun densify(l: Line, lat: Double, lon: Double, emit: (Double, Double, Double, Double) -> Unit) {
        for (i in 0 until l.lat.size - 1) {
            val a0 = l.lat[i]; val o0 = l.lon[i]; val a1 = l.lat[i + 1]; val o1 = l.lon[i + 1]
            val seg = TrackStats.distanceM(a0, o0, a1, o1)
            val d = TrackStats.distanceM(lat, lon, a0, o0)
            val step = max(MIN_SPACING_M, d * SPACING_SHARE)
            val n = max(1, (seg / step).toInt())
            for (k in 0 until n) {
                val t = k.toDouble() / n
                val la = a0 + (a1 - a0) * t
                val lo = o0 + (o1 - o0) * t
                emit(la, lo, TrackStats.distanceM(lat, lon, la, lo), TrackStats.bearingDeg(lat, lon, la, lo))
            }
            if (i == l.lat.size - 2) emit(a1, o1, TrackStats.distanceM(lat, lon, a1, o1), TrackStats.bearingDeg(lat, lon, a1, o1))
        }
    }

    /** Tiles at [z] over the square around ([lat], [lon]) of half side [radiusM]. */
    private fun tilesOver(lat: Double, lon: Double, radiusM: Double, z: Int): List<Pair<Int, Int>> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * cos(lat * PI / 180))
        val x0 = floor(WebMercator.lonToX(lon - dLon, z)).toInt()
        val x1 = floor(WebMercator.lonToX(lon + dLon, z)).toInt()
        val y0 = floor(WebMercator.latToY(lat + dLat, z)).toInt()
        val y1 = floor(WebMercator.latToY(lat - dLat, z)).toInt()
        val out = ArrayList<Pair<Int, Int>>()
        for (y in y0..y1) for (x in x0..x1) out += x to y
        require(out.size <= 600) { "${out.size} tiles at z$z: narrow the band" }
        return out
    }

    /** A grid of segments in local metres, for the nearest distance from a point. */
    private class SegIndex(lines: List<Line>, val lat0: Double, val lon0: Double) {
        val kx = 111_320.0 * cos(lat0 * PI / 180)
        val ky = 111_320.0
        val cell = 1000.0
        val grid = HashMap<Long, MutableList<DoubleArray>>()
        init {
            for (l in lines) for (i in 0 until l.lat.size - 1) {
                val ax = (l.lon[i] - lon0) * kx; val ay = (l.lat[i] - lat0) * ky
                val bx = (l.lon[i + 1] - lon0) * kx; val by = (l.lat[i + 1] - lat0) * ky
                val s = doubleArrayOf(ax, ay, bx, by)
                for (cx in floor(minOf(ax, bx) / cell).toInt()..floor(maxOf(ax, bx) / cell).toInt())
                    for (cy in floor(minOf(ay, by) / cell).toInt()..floor(maxOf(ay, by) / cell).toInt())
                        grid.getOrPut(key(cx, cy)) { ArrayList() } += s
            }
        }
        fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        fun nearestM(la: Double, lo: Double): Double {
            val px = (lo - lon0) * kx; val py = (la - lat0) * ky
            val cx = floor(px / cell).toInt(); val cy = floor(py / cell).toInt()
            var best = Double.POSITIVE_INFINITY
            for (dx in -2..2) for (dy in -2..2) grid[key(cx + dx, cy + dy)]?.forEach { s ->
                val vx = s[2] - s[0]; val vy = s[3] - s[1]
                val len2 = vx * vx + vy * vy
                val t = if (len2 == 0.0) 0.0 else (((px - s[0]) * vx + (py - s[1]) * vy) / len2).coerceIn(0.0, 1.0)
                val ex = s[0] + vx * t - px; val ey = s[1] + vy * t - py
                best = minOf(best, sqrt(ex * ex + ey * ey))
            }
            return best
        }
    }

    companion object {
        /** The road stands this far above the terrain's value (a car's height; the cell's own slope is the tolerance). */
        const val ROAD_HEIGHT_M = 1.0
        const val MIN_SPACING_M = 30.0
        const val SPACING_SHARE = 0.002

        fun widthDp(cls: String, d: Double): Double {
            val base = when (cls) { "motorway" -> 2.4; "trunk" -> 2.0; "primary" -> 1.7; else -> 1.2 }
            return (base * (3000.0 / max(d, 3000.0)).let { sqrt(it) }).coerceAtLeast(0.6)
        }

        fun colour(cls: String, d: Double, rangeM: Double): Color {
            val c = when (cls) { "motorway" -> Color(0xD0, 0x50, 0x30); "trunk" -> Color(0xE0, 0x80, 0x30); "primary" -> Color(0xE8, 0xB0, 0x30); else -> Color(0xF4, 0xF0, 0xE0) }
            val a = (255 * (1.0 - 0.6 * (d / rangeM))).roundToInt().coerceIn(60, 255)
            return Color(c.red, c.green, c.blue, a)
        }
    }
}

private fun r1(d: Double) = (d * 10).roundToLong() / 10.0
private fun r2(d: Double) = (d * 100).roundToLong() / 100.0
