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
import io.github.jasondorjeshort.dystopo.aircraft.AircraftFetch
import io.github.jasondorjeshort.dystopo.aircraft.AircraftQuery
import io.github.jasondorjeshort.dystopo.aircraft.AircraftTracker
import io.github.jasondorjeshort.dystopo.aircraft.Observer
import io.github.jasondorjeshort.dystopo.aircraft.ReadsbParser
import io.github.jasondorjeshort.dystopo.aircraft.ReplaySource
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.dem.SummitRule
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.horizon.FixIn
import io.github.jasondorjeshort.dystopo.horizon.Height
import io.github.jasondorjeshort.dystopo.horizon.HorizonFlights
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.horizon.SkyRange
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationPlaceLine
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationResolver
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import io.github.jasondorjeshort.dystopo.horizon.ViewVia
import io.github.jasondorjeshort.dystopo.maplibre.JsonWriter
import io.github.jasondorjeshort.dystopo.png.TerrariumPngDecoder
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.sources.elevation.Geoids
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import java.io.File

/**
 * T531 (ADR 0085 rule 9): `viewlocation` resolves the view location at a chosen point offline, as the phone's
 * `GET /viewlocation` does, and places a recorded file's aircraft on its sky: the resolved fix (`ViewLocationResolver`:
 * height, altitude, ground, eye, aloft, summit rule), the layers off with their reasons, the place line
 * (`ViewLocationPlaceLine`, flights answered at the recording's last answer) and each aircraft as the Flights layer places
 * it from the view location's eye (`HorizonFlights.of`, hidden by the place's own skyline).
 *
 * `--area <name> --at <lat>,<lon> [--name <n> --tag <m>] [--height ground|agl:<m>|msl:<m>] [--aircraft <file|folder>]
 * [--no-terrain] [--dem <pack>|--source <id>]`. The aircraft: a replay file (`frames`, as the app's replay; `--t` seconds
 * into it), one saved readsb answer, or a recorded folder (`devtool aircraft --record`; every `poll-*.json` fed in order).
 * `--no-terrain`: no ground is read (the height unknown, the eye at sea level plus eye height, nothing hidden).
 */
class ViewLocationCommand : CliktCommand(name = "viewlocation") {
    override fun help(context: Context) =
        "The view location at a chosen point (ADR 0085): the resolved fix, the layers off, the place line and a recorded file's aircraft placed from its eye; prints a JSON report."

    private val area by option("--area", help = "a named area (public, areas.json): its centre is the default point")
    private val at by option("--at", help = "lat,lon of the chosen point (default the area's centre)")
    private val name by option("--name", help = "the point's name (as a named feature chosen on the map: \"At <name>\")")
    private val tag by option("--tag", help = "the named feature's tagged height, metres (the summit rule's tag)").double()
    private val heightArg by option("--height", help = "ground, agl:<m> or msl:<m> (default: the source's default, the ground)")
    private val aircraft by option("--aircraft", help = "a replay file, a saved readsb answer, or a recorded folder")
    private val t by option("--t", help = "with a replay file: seconds into it").double().default(60.0)
    private val noTerrain by option("--no-terrain", help = "read no ground: the height unknown").flag()
    private val dem by option("--dem", help = "DEM pack (Terrarium PMTiles) to read instead of --source").file(mustExist = true, canBeDir = false)
    private val source by option("--source", help = "elevation source (when no --dem)").choice(*ElevationSource.ids.toTypedArray()).default("best")
    private val rangeKm by option("--range-km", help = "the skyline's range, km (the hiding test)").double().default(30.0)
    private val skyRange by option("--sky-range", help = "overhead, near or all").choice("overhead", "near", "all").default("all")
    private val units by option("--units", help = "m or ft").choice("m", "ft").default("m")
    private val offsetH by option("--utc-offset", help = "the phone's UTC offset for the place line, hours").double().default(0.0)

    override fun run() {
        val t0 = System.nanoTime()
        val box = area?.let { Areas.resolve(it, null).second }
        val (lat, lon) = at?.let { s -> s.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: throw UsageError("--at takes lat,lon") }
            ?: box?.let { (it.south + it.north) / 2 to (it.west + it.east) / 2 }
            ?: throw UsageError("--at or --area is required")
        val height = heightArg?.let { Height.parse(it) ?: throw UsageError("--height takes ground, agl:<m> or msl:<m>") }
        val point = HorizonPoint(lat, lon, name, tag)
        val src = ViewLocationSource.At(point, ViewVia.DEBUG)
        val summit = SummitRule(tag, name)

        // The ground at the place: a sweep on the ground under the summit rule (its observer's ground), as the phone's Horizon view.
        var terrainMs = 0L
        var groundProfile: HorizonProfile? = null
        var read: ((MercatorWindow) -> ElevationGrid)? = null
        if (!noTerrain) {
            val tt = System.nanoTime()
            read = reader()
            val terrain = Viewshed.terrain(Viewshed.plan(lat, lon, rangeKm * 1000), read)
            groundProfile = Horizon.sweep(terrain, lat, lon, rangeM = rangeKm * 1000, observerHeightM = Horizon.EYE_HEIGHT_M, summit = summit)
            terrainMs = (System.nanoTime() - tt) / 1_000_000
        }
        val groundM = groundProfile?.groundM
        val fix = ViewLocationResolver.resolve(src, height, null, down = false, flying = false, groundM = groundM)!!
        // The skyline the flights are hidden by: the ground one, or swept again from the height aloft.
        val profile = groundProfile?.let { g ->
            if (fix.altM == null) g else {
                val r = read!!
                val aloftM = LookDown.heightAboveGround(fix.altM!!, g.groundM)
                val reach = if (LookDown.aloft(aloftM)) Viewshed.MAX_RANGE_M else rangeKm * 1000 // the plan's farthest (the phone aloft reads 200 km)
                Horizon.sweep(Viewshed.terrain(Viewshed.plan(lat, lon, reach), r), lat, lon, rangeM = reach, observerHeightM = aloftM)
            }
        }

        // The aircraft: fed to the tracker as the phone's poller does, the tracker's observer the place (no phone here).
        val und = runCatching { Geoids.egm2008.undulation(lat, lon) }.getOrNull()
        val tracker = AircraftTracker()
        var nowMs: Long? = null
        var answeredAtMs: Long? = null
        var feed: String? = null
        aircraft?.let { path ->
            val f = File(path)
            if (!f.exists()) throw UsageError("--aircraft: $path not found")
            val q = AircraftQuery(AircraftQuery.round(lat), AircraftQuery.round(lon), 100)
            if (f.isDirectory) {
                val polls = f.listFiles { x -> x.name.startsWith("poll-") && x.name.endsWith(".json") }!!.sortedBy { it.name.removePrefix("poll-").removeSuffix(".json").toLongOrNull() ?: 0L }
                if (polls.isEmpty()) throw UsageError("--aircraft: no poll-*.json in $path")
                for (p in polls) {
                    val ms = p.name.removePrefix("poll-").removeSuffix(".json").toLong()
                    tracker.onFetch(AircraftFetch.Ok(ReadsbParser.parse(p.readText(), ms), 0L, null), ms, und)
                    nowMs = ms
                }
                feed = "recorded folder, ${polls.size} answers"
            } else {
                val text = f.readText()
                if ("\"frames\"" in text) {
                    val rs = ReplaySource(ReplaySource.Replay.parse(text), 0L)
                    var s = 0.0
                    while (s <= t) {
                        val ms = (s * 1000).toLong()
                        tracker.onFetch(rs.poll(q, ms), ms, und)
                        s += 20.0
                    }
                    nowMs = (t * 1000).toLong()
                    feed = "replay at ${t} s"
                } else {
                    val ms = f.lastModified()
                    tracker.onFetch(AircraftFetch.Ok(ReadsbParser.parse(text, ms), 0L, null), ms, und)
                    nowMs = ms
                    feed = "one readsb answer"
                }
            }
            answeredAtMs = nowMs
        }
        val range = SkyRange.of(skyRange)!!
        val eye = HorizonFlights.Eye(fix.lat, fix.lon, fix.eyeM)
        val held = nowMs?.let { n -> tracker.view(n, Observer(fix.lat, fix.lon, fix.eyeM, und), null) }.orEmpty()
        val placed = nowMs?.let { n -> HorizonFlights.of(held, eye, profile, range, n) }.orEmpty()
        val offsetMs = Math.round(offsetH * 3_600_000)
        val line = ViewLocationPlaceLine.line(fix, point, emptyList(), if (units == "ft") ContourUnits.FEET else ContourUnits.METERS, answeredAtMs, offsetMs)
        val report = linkedMapOf<String, Any?>(
            "area" to area, "at" to listOf(lat, lon), "name" to name, "tagM" to tag,
            "source" to linkedMapOf("kind" to src.key, "via" to src.via.key),
            "height" to linkedMapOf("mode" to fix.height.key, "set" to (height != null), "inEffectM" to fix.inEffectM?.let { Math.round(it * 10) / 10.0 }, "clamped" to fix.clamped, "waits" to fix.waits),
            "fix" to linkedMapOf(
                "lat" to fix.lat, "lon" to fix.lon, "altM" to fix.altM?.let { Math.round(it * 10) / 10.0 }, "groundM" to fix.groundM?.let { Math.round(it * 10) / 10.0 },
                "eyeM" to Math.round(fix.eyeM * 10) / 10.0, "aloft" to fix.aloft, "summitRule" to (fix.summit != null), "heightUnknown" to fix.heightUnknown, "asOfMs" to fix.asOfMs,
            ),
            "terrain" to if (noTerrain) null else linkedMapOf("source" to (dem?.name ?: source), "rangeKm" to rangeKm, "chosenBy" to groundProfile?.observer?.chosenBy, "ms" to terrainMs),
            "layersOff" to ViewLocationResolver.layersOff(fix, down = false).mapKeys { it.key.key },
            "placeLine" to line.text,
            "flights" to linkedMapOf(
                "file" to aircraft?.let { File(it).name }, "feed" to feed, "skyRange" to range.key, "held" to held.size, "placed" to placed.size,
                "hidden" to placed.count { it.hidden },
                "aircraft" to placed.map { s ->
                    linkedMapOf(
                        "hex" to s.hex, "label" to s.label, "bearingDeg" to Math.round(s.bearingDeg * 10) / 10.0, "elevationDeg" to Math.round(s.elevationDeg * 100) / 100.0,
                        "distanceM" to Math.round(s.distanceM), "altitudeM" to s.aircraft.altitudeM?.let { Math.round(it) }, "hidden" to s.hidden, "stale" to s.stale,
                    )
                },
            ),
            "ms" to (System.nanoTime() - t0) / 1_000_000,
        )
        echo(reportJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), reportJson.parseToJsonElement(JsonWriter.write(report))))
    }

    /** The elevation read: the --dem pack, else the --source (cached under DYSTOPO_CACHE). */
    private fun reader(): (MercatorWindow) -> ElevationGrid {
        val demFile = dem
        if (demFile != null) {
            val reader = PmtilesReader.open(FileRangeSource(demFile), Gzip.decompressors)
            val hd = reader.header
            val pyramid = DemPyramid(hd.minZoom, hd.maxZoom, TerrariumPngDecoder(ZlibInflate.decompressor, imageIoDecoder), cacheTiles = 512) { z, x, y ->
                synchronized(reader) { reader.tile(z, x, y) }
            }
            return { win -> pyramid.window(win.zoom, win.x0, win.y0, win.width, win.height) }
        }
        val src = ElevationSource.byId(source)
        return { win -> src.fetch(win).grid }
    }
}
