package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.server.*

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.gpx.Gpx
import io.github.jasondorjeshort.dystopo.gpx.GpxDocument
import io.github.jasondorjeshort.dystopo.gpx.TrackDrawing
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.TileHash
import io.github.jasondorjeshort.dystopo.geo.BoundingBox
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.model.Track
import io.github.jasondorjeshort.dystopo.model.TrackPoint
import io.github.jasondorjeshort.dystopo.model.TrackSegment
import io.github.jasondorjeshort.dystopo.packs.PackNames
import io.github.jasondorjeshort.dystopo.packs.PackRole
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.jasondorjeshort.dystopo.model.RouteDirections
import io.github.jasondorjeshort.dystopo.model.RoutePath
import io.github.jasondorjeshort.dystopo.model.RoutePlan
import io.github.jasondorjeshort.dystopo.model.SavedDirections
import io.github.jasondorjeshort.dystopo.routing.Avoided
import io.github.jasondorjeshort.dystopo.routing.Crow
import io.github.jasondorjeshort.dystopo.routing.DemElevation
import io.github.jasondorjeshort.dystopo.store.SqlTrackStore
import io.github.jasondorjeshort.dystopo.store.db.TrackDb
import io.github.jasondorjeshort.dystopo.sync.Bundle
import java.util.Properties
import io.github.jasondorjeshort.dystopo.routing.Directions
import io.github.jasondorjeshort.dystopo.routing.DriveMetric
import io.github.jasondorjeshort.dystopo.routing.DriveOverlay
import io.github.jasondorjeshort.dystopo.routing.DrivePreference
import io.github.jasondorjeshort.dystopo.routing.ElevationSampler
import io.github.jasondorjeshort.dystopo.routing.FuelModel
import io.github.jasondorjeshort.dystopo.routing.GraphSource
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileCache
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.OverlayCellFile
import io.github.jasondorjeshort.dystopo.routing.Surface
import io.github.jasondorjeshort.dystopo.routing.WayAttrs
import io.github.jasondorjeshort.dystopo.routing.WayClass
import io.github.jasondorjeshort.dystopo.routing.WayLine
import io.github.jasondorjeshort.dystopo.routing.TileRouter
import io.github.jasondorjeshort.dystopo.routing.TiledGraph
import io.github.jasondorjeshort.dystopo.routing.WholeGraph
import io.github.jasondorjeshort.dystopo.routing.DirectionsText
import io.github.jasondorjeshort.dystopo.routing.RouteResult
import io.github.jasondorjeshort.dystopo.routing.Router
import io.github.jasondorjeshort.dystopo.routing.RoadNameLookup
import io.github.jasondorjeshort.dystopo.routing.RoadNameTiles
import io.github.jasondorjeshort.dystopo.routing.RoadNames
import io.github.jasondorjeshort.dystopo.routing.RoutingGraph
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.PieceFile
import io.github.jasondorjeshort.dystopo.routing.PieceKey
import io.github.jasondorjeshort.dystopo.routing.LinePrice
import io.github.jasondorjeshort.dystopo.routing.PlannedRoute
import io.github.jasondorjeshort.dystopo.routing.RoutePrice
import io.github.jasondorjeshort.dystopo.routing.ProfileLimits
import io.github.jasondorjeshort.dystopo.routing.SpeedProfile
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos

/**
 * Offline route planning over a pack's trail network (T45):
 * - `route --pack out/rainier-outdoors.pmtiles --from 46.7865,-121.7365 --to 46.8025,-121.7290 [--mode hike|bike|drive]
 *   [--osm out/rainier-outdoors.pmtiles] [--gpx out/route.gpx]`: opens `<archive>-graph.idx` next to the pack
 *   (the archive's whole file name, T49: `rainier-outdoors-graph.idx`)
 *   (building it first when missing or stale), plans the route, renders it over the DEM pack's terrain
 *   with an elevation profile (`out/route-<pack>.png`) and prints the route as JSON. Exit 1 when no route.
 *   T102: the route's turn directions are in `route.instructions` (type, priority, distance along, way, turn,
 *   lead distance, the stretch after it) and, as text with the stretch each one starts, in `directions`
 *   (in `--units`, ft by default as for the render; every priority, the default level's count in `shown`).
 *   T116: the texts carry the default level's "then" cues ([Directions.cued]; `thenCues` counts them).
 *   T502: `route.grades` (the trails' sac_scale grades, poorly visible and informal metres, the stretches) and, on foot
 *   and on a bike, `gradeText`: the card's grade line, the sheet's totals and rows, in `--units`.
 *   T108: `trip` follows the route as a phone keeps it: saved as a trip with its directions (the phone's Keep) in one
 *   store, synced as a sync bundle (encoded, gzipped, decoded) into a second store with no graph (the stores
 *   `sync-sim --store sql` uses: SqlTrackStore over in-memory SQLite) and loaded there; `same` says the directions
 *   loaded there are the ones saved (`text` lists them as `directions` does), with the ops, bundle bytes and the
 *   `directions` field's size.
 *   T108: `--mode crow` is the straight line between the points (no graph: `--pack` only names the default DEM, or give
 *   `--dem`), with `route.bearingDeg`, the profile from the DEM and one arrival in `instructions`.
 *   T281: drives plan on the drive search over directed-edge states (ADR 0062); `--no-turns` plans them on the node
 *   search instead (the owner's fast option). T282: `--prefer time|quick` (the phone's Plan drives for; `--no-turns` is
 *   `--prefer quick`); a drive on the drive search pays for its turns and its `route` JSON has `turns` and `turnCostS`
 *   (the seconds, in `timeS`). `--overlay-min-km K` routes over the graph file's z11 tiles with a drive
 *   overlay for drives of K km or more (the server's 40 km is too long for a public pack) and reports the overlay
 *   (cells built, their milliseconds) in `search.overlay`.
 *   T283: `search.drivingSide` (`left` or `right`, drives only): the side the turns are priced for, from the table at
 *   the start ([io.github.jasondorjeshort.dystopo.routing.DrivingSides]).
 *   T284 (ADR 0063): `--prefer fuel` plans least fuel (the drive search on the fuel model's costs); every drive's `route`
 *   JSON names its `metric` (`time` or `fuel`) beside `cost` and carries `fuelIndex` (its fuel in the model's joules, for
 *   comparing routes only), and `search.metric` and `search.fuelModel` say which ran. `--overlay-warm` (with
 *   `--overlay-min-km`) first builds every overlay cell of the graph file for the metric, both levels, as the server's
 *   warm-up does, writes the cell file next to the graph file (`<archive>-overlay.idx`, or `<archive>-overlay-fuel.idx`
 *   for fuel) and reports `search.overlayWarm`. `--fixture devtool/fixtures/fuel-pass.json --drive west-east` routes on
 *   the committed synthetic fixture instead of a pack (no PNG: it has no DEM).
 *   T290: `--breakdown` (drives) adds `breakdown`, the route's cost table under its `--prefer`, as the drive search sums
 *   it ([TileRouter.price]: per edge, per turn, per overlay shortcut and border crossing, and the totals); `--against
 *   time|fuel|quick` also plans that preference's route and prices each route under both (`against`). `--price <gpx>`
 *   plans nothing: it prices the GPX's line (its first route, else its first track), which must lie on the graph's own
 *   geometry as `--gpx` writes it ([TileRouter.priceLine]); any other line is refused (exit 1) at its first point off it.
 *   T291: `--profile` (drives) adds `profile`, the route's speed profile ([io.github.jasondorjeshort.dystopo.routing.SpeedProfile]:
 *   time and fuel from a forward and backward pass under `--profile-limits low|first|high`) beside `table`, the table
 *   model's time and fuel; under a preference other than time also `againstTime`, the least-time route's figures and the
 *   saving in percent by each model. Without `--profile` nothing changes.
 *   T433 (ADR 0073, layer B): `--coarse` drives on the major-roads graph built in the builder's coarse mode from the
 *   public source's z7 tiles over `--box w,s,e,n` (`us`: the contiguous states; default the ends' box plus a degree), no
 *   pack: the report has the tiles, the coarse estimate, the build's time and heap peak, `distanceKm`, and `withinRef`
 *   (within 5% of `--ref-km` or of a known reference such as Seattle to Yakima, 229.3 km; null without one). The ends
 *   snap up to 25 km unless `--snap` is given. PNG `out/route-coarse.png` unless `--no-render` ([CoarseRoute]).
 *   T435 (ADR 0073, the join): `--tour` plans five drives joined across layer B between public places and judges each
 *   against its reference ([RouteTour]): `tour.passed`, per drive the distance, reference, time and km per layer; exit 1
 *   when it does not pass. PNG `out/route-tour.png` unless `--no-render`.
 *   T476: the directions name the ways the graph leaves unnamed from the pack's `transportation_name` layer ([RoadNames]:
 *   an OpenMapTiles pack's names and numbers); `directions.unnamed` counts the instructions still saying a class word
 *   ("the road") and `directions.names` the look-up's counters (lookups, named, tile reads); `--no-names` turns it off.
 *   T504: `--loop --from lat,lon --minutes N | --km N` plans up to three round trips instead of a route
 *   ([io.github.jasondorjeshort.dystopo.routing.LoopPlanner], `runLoop`): each loop's distance, time, climb, reused share,
 *   exposure and memory, the phone's settle budget against the peak leg, one PNG with the loops in distinct colours.
 *   T526: `--busy avoid|balanced|prefer` (the phone's Busy roads, default balanced; a route and `--loop`): how hike and bike
 *   weigh busy roads ([io.github.jasondorjeshort.dystopo.routing.BusyRoads]: Avoid doubles each class's excess weight over
 *   1.0, Prefer halves it); `search.busy` and the hike or bike `route.busy` say which ran. Drives ignore it.
 * - T476: `route omt-pack --area <name> [--out ...]`: an OpenMapTiles-schema vector pack of the area (z0 to 14) from the
 *   public source's tiles through the tile cache (fetched one at a time where missing), for drives whose graph has no names.
 * - `route build --pack ... [--dem ...]`: (re)builds the graph and reports size, timings and counters; T281:
 *   `driveStates`, the drive search's states per junction on this graph.
 *
 * Elevations come from the pack's DEM archive (`<name>-dem.pmtiles` next to it, or `--dem`).
 */
class RouteCommand : CliktCommand(name = "route") {
    init {
        subcommands(RouteBuildCommand(), RouteAreaCommand(), RouteOmtPackCommand())
    }

    override val invokeWithoutSubcommand = true

    override fun help(context: Context) =
        "Plan a route along the trails of a vector pack (graph built on demand next to it as <archive name>-graph.idx, e.g. out/rainier-outdoors-graph.idx), render it and print JSON; `route build` (re)builds the graph."

    private val pack by option("--pack", help = "Vector PMTiles pack (outdoors or OpenMapTiles schema)").file(mustExist = true, canBeDir = false)
    private val dem by option("--dem", help = "DEM pack for elevation and the render (default: <name>-dem.pmtiles next to --pack)").file(mustExist = true, canBeDir = false)
    private val from by option("--from", help = "Start lat,lon")
    private val to by option("--to", help = "End lat,lon")
    private val mode by option("--mode", help = "hike (default), bike, drive (T73: the roads in the pack, one-ways and speed limits) or crow (T108: a straight line, no graph)").choice("hike", "bike", "drive", "crow").default("hike")
    private val snap by option("--snap", help = "How far (m) a point may be from the nearest trail or road").double().default(Router.DEFAULT_SNAP_M)
    private val name by option("--name", help = "Route name").default("Route")
    private val graphFile by option("--graph", help = "Graph file (default: <archive name>-graph.idx next to the pack, e.g. rainier-outdoors-graph.idx)").file()
    private val gpx by option("--gpx", help = "Write the route as GPX here").file()
    private val noRender by option("--no-render", help = "Skip the PNG").flag()
    private val prefer by option("--prefer", help = "How a drive is planned (T282, the phone's Plan drives for): time (default: least time, turns priced), quick (quicker planning, blind to turns) or fuel (T284: least fuel, an estimate for an average car)").choice(*DrivePreference.entries.map { it.key }.toTypedArray())
    private val noTurns by option("--no-turns", help = "The same as --prefer quick (T281's switch)").flag()
    private val overlayMinKm by option("--overlay-min-km", help = "Route over the graph tiles with a drive overlay for drives this many km or more apart (T281; the server uses 40)").double()
    private val overlayWarm by option("--overlay-warm", help = "With --overlay-min-km: first build every overlay cell of the graph file for the drive's metric and write its cell file next to the graph file (T284)").flag()
    private val fixture by option("--fixture", help = "Route on a synthetic road fixture (JSON, e.g. devtool/fixtures/fuel-pass.json) instead of a pack (T284)").file(mustExist = true, canBeDir = false)
    private val drive by option("--drive", help = "With --fixture: the label of one of its drives (its start and end; a drive)")
    private val zoomOption by option("--zoom", help = "Render zoom (default: the deepest up to 15 that fits about 12 Mpx)").int().restrictTo(8..16)
    private val style by StyleOptions()
    private val out by option("--out", help = "Output PNG (default out/route-<pack>.png)").file()
    private val breakdown by option("--breakdown", help = "Drives: add the route's cost table under its --prefer, edge by edge and turn by turn, as the search sums it (T290)").flag()
    private val against by option("--against", help = "With --breakdown: also plan the drive under this preference and price each route under both (T290)").choice(*DrivePreference.entries.map { it.key }.toTypedArray())
    private val priceGpx by option("--price", help = "Instead of planning, price the drive along this GPX's line under --prefer: a line route --gpx wrote from this graph; any other is refused (T290)").file(mustExist = true, canBeDir = false)
    private val profile by option("--profile", help = "Drives: add the route's speed profile (time and fuel from a forward and backward pass under acceleration, braking, bend and turn limits) beside the table model's figures; under a preference other than time also the least-time route's (T291)").flag()
    private val profileLimits by option("--profile-limits", help = "With --profile: the limits' set, the low end, the first values or the high end of each range (T291)").choice("low", "first", "high").default("first")
    // T433 (ADR 0073, layer B)
    private val coarse by option("--coarse", help = "Drive on the major-roads graph built from the public source's z7 tiles over --box (no pack; T433)").flag()
    private val coarseBox by option("--box", help = "With --coarse: w,s,e,n, or us for the contiguous states (default: the ends' box plus a degree)")
    private val refKm by option("--ref-km", help = "With --coarse: the reference distance in km withinRef is judged against (default: a known reference for these ends)").double()
    // end T433
    // T435 (ADR 0073, the join)
    private val tour by option("--tour", help = "Five drives joined across the major roads between public places (Sea-Tac, Paradise, Yakima, Spokane, Portland), each against a reference distance; tour.passed (T435)").flag()
    // end T435
    // T456 (ADR 0049 C, proposal 0081)
    private val partitioned by option("--partitioned", help = "Build the graph one z11 partition at a time (--pack, or --area/--bbox over the public source's z14 tiles): per-partition heap, the densest partition; with --from/--to the route on it (T456)").flag()
    private val measure by option("--measure", help = "With --partitioned: also build every partition alone (proposal 0081's B) and report the twins across their borders, the z13-to-z14 seam, approxBytes and the settle counts of drives (T456)").flag()
    private val partArea by option("--area", help = "With --partitioned: an area of areas.json, its z14 tiles from the public source through the tile cache")
    private val partBbox by option("--bbox", help = "With --partitioned: w,s,e,n in place of --area")
    private val partDir by option("--part-dir", help = "With --partitioned: where the files go (default out/partitioned-<pack or area>)").file()
    private val onePass by option("--one-pass", help = "With --partitioned: also build the one-pass graph and compare the two files byte for byte").flag()
    private val stopAfter by option("--stop-after", help = "With --partitioned: stop after this many partitions (an interruption; the next run resumes)").int()
    private val seamSample by option("--seam-sample", help = "With --measure: the seam statistics over this many partitions, densest first (default all)").int()
    private val settleKm by option("--settle-km", help = "With --measure: the drives' crow distances, km (default 25,50,100,150)").default("25,50,100,150")
    private val settleMax by option("--settle-max", help = "With --measure: the settle budget of each measured search (default 5,000,000)").int().default(5_000_000)
    // end T456
    // T577
    private val pieces by option("--pieces", help = "With --partitioned: the routing pieces (ADR 0089 item 11): each map block's from its own tiles and heights, under its key, read through the index by square, and hike, bike and drive routes on them against the one graph; the tile hashes' times; the ends lost at the blocks' borders").flag()
    private val tilesDir by option("--tiles-dir", help = "With --partitioned and --area or --bbox: read the z14 tiles from this folder (<z>/<x>/<y>.pbf, a build's folder of the tile cache) and fetch nothing").file(mustExist = true, canBeFile = false)
    private val againstTiles by option("--against-tiles", help = "With --pieces: a second such folder, another build's: how many tiles differ in bytes and how many in content hash").file(mustExist = true, canBeFile = false)
    // end T577
    // T476
    private val noNames by option("--no-names", help = "Directions from the graph's names alone: no look-up of unnamed roads in the pack's transportation_name layer (T476, the before of a comparison)").flag()
    // end T476
    // T480
    private val avoidedBudget by option("--avoided-budget", help = "The avoided-road check's settle budget as a multiple of the route's own settles (default 1, as the phone; a measurement may raise it to read the ratio past it; T480)").double().default(1.0)
    // end T480
    // T504
    private val loop by option("--loop", help = "Round trips from --from instead of a route to --to: up to three loops for --minutes or --km, on foot or by bike, ranked by ground over 30 degrees along them; one PNG with each loop in its own colour (T504)").flag()
    private val minutes by option("--minutes", help = "With --loop: the loops' target time, minutes").double()
    private val km by option("--km", help = "With --loop: the loops' target distance, km").double()
    // end T504
    // T526
    private val busy by option("--busy", help = "How hike and bike weigh busy roads (T526, the phone's Busy roads): avoid, balanced (default) or prefer").choice(*io.github.jasondorjeshort.dystopo.routing.BusyRoads.entries.map { it.key }.toTypedArray())
    private val busyRoads: io.github.jasondorjeshort.dystopo.routing.BusyRoads get() = io.github.jasondorjeshort.dystopo.routing.BusyRoads.read(busy)
    // end T526

    /** T290, T291: a plan keeps its steps when a table or a profile is asked for. */
    private val keepTrace: Boolean get() = breakdown || profile

    override fun run() {
        if (currentContext.invokedSubcommand != null) return
        if (coarse) return runCoarse() // T433
        if (tour) return runTour() // T435
        if (loop) return runLoop() // T504
        if (partitioned) return PartitionedRoute.run(this, PartitionedRoute.Options(pack, dem, partArea, partBbox, partDir, onePass, stopAfter, measure, seamSample, settleKm, settleMax, from?.let { latLon(it, "--from") }, to?.let { latLon(it, "--to") }, TravelMode.of(mode) ?: TravelMode.HIKE, snap, pieces, tilesDir, againstTiles)) // T456, T577
        if ((breakdown || priceGpx != null || profile) && mode != "drive" && fixture == null) throw UsageError("--breakdown, --price and --profile price drives: add --mode drive")
        if (against != null && !breakdown) throw UsageError("--against needs --breakdown")
        fixture?.let { return runFixture(it) }
        val crow = mode == "crow"
        val packFile = pack ?: dem.takeIf { crow } ?: throw UsageError("--pack is required (for --mode crow, --pack or --dem)")
        priceGpx?.let { return runPrice(packFile, it) }
        val (fromLat, fromLon) = latLon(from ?: throw UsageError("--from lat,lon is required"), "--from")
        val (toLat, toLon) = latLon(to ?: throw UsageError("--to lat,lon is required"), "--to")
        val timings = Timings()
        val demFile = dem ?: RouteGraphs.defaultDem(packFile)
        val report = linkedMapOf<String, Any?>("pack" to pack?.path, "dem" to demFile?.path)
        var avoidedCheck: Avoided.Check? = null // T480
        val result = if (crow) {
            // T108: no graph; the DEM pack's heights along the line.
            val sampler = demFile?.let { DemElevation(RouteGraphs.pyramid(it, cacheTiles = 64)) }
            report["graph"] = null
            timings.time("route") { RouteResult.Found(Crow.plan(fromLat, fromLon, toLat, toLon, sampler, name)) }
        } else {
            val (graph, info) = timings.time("graph") { RouteGraphs.openOrBuild(packFile, demFile, graphFile) }
            // T281: the whole graph as one piece (as before), or its z11 tiles with a drive overlay (--overlay-min-km).
            val minKm = overlayMinKm
            // T281: the one place the switches are read; T282: --prefer, --no-turns its alias for quick.
            val preference = if (noTurns) DrivePreference.QUICK else DrivePreference.read(prefer)
            val overlay = minKm?.let { DriveOverlay(clock = { System.nanoTime() / 1_000_000 }) }
            var warmed: Map<String, Any?>? = null
            // T290: a router per preference (--against plans a second drive on the same graph and overlay); a plan keeps
            // its steps only when --breakdown asks for its table.
            var tiled: TiledGraph? = null
            if (overlay != null && minKm != null) {
                val graphFile = File(info["file"] as String)
                val archive = GraphTileFile.open(graphFile.readBytes())
                tiled = TiledGraph(listOf(archive))
                if (overlayWarm) warmed = timings.time("overlayWarm") { warm(overlay, archive, tiled, preference.metric, graphFile, packFile) }
            }
            // T476: the turn directions' names from the pack's label layer, one lookup per plan (the last one's counters reported).
            val roadNames = if (noNames) null else namesFrom(packFile)
            fun router(p: DrivePreference): TileRouter = if (tiled == null || minKm == null) TileRouter(WholeGraph(graph), driveTurns = p.turns, metric = p.metric, keepTrace = keepTrace, roadNames = roadNames, busy = busyRoads)
                else TileRouter(tiled, overlay, driveTurns = p.turns, minDistanceM = minKm * 1000, metric = p.metric, keepTrace = keepTrace, roadNames = roadNames, busy = busyRoads) // T526: busy
            val router = router(preference)
            timings.time("derive") { graph.adjStart; graph.component; graph.nearest(fromLat, fromLon, 1.0) }
            report["graph"] = info + ("summary" to graph.json())
            val r = timings.time("route") { router.route(fromLat, fromLon, toLat, toLon, TravelMode.of(mode)!!, snap, name) }
            report["search"] = searchJson(preference, mode, fromLat, fromLon, minKm, overlay, warmed)
            val planOther = { p: DrivePreference -> router(p).route(fromLat, fromLon, toLat, toLon, TravelMode.DRIVE, snap, name) }
            if (r is RouteResult.Found && breakdown) breakdownInto(report, router, r.plan, timings, planOther)
            if (r is RouteResult.Found && profile) profileInto(report, router, r.plan, timings, planOther)
            // T480: the closed road a much cheaper route of the same ends would use, for every mode (its own name lookup,
            // so the directions' counters stay the plan's).
            if (r is RouteResult.Found) {
                val keep = lastNames
                val names = roadNames?.invoke()
                lastNames = keep
                avoidedCheck = timings.time("avoided") { Avoided.find(router, r.plan, names, clock = { System.currentTimeMillis() }, budgetFactor = avoidedBudget) }
            }
            r
        }
        when (result) {
            is RouteResult.Failed -> {
                report["route"] = null
                report["failure"] = result.json()
                report["timingsMs"] = timings.ms
                echo(pretty(report))
                throw ProgramResult(1)
            }
            is RouteResult.Found -> {
                val plan = result.plan
                report["route"] = plan.json()
                // T480: the road the route avoided because the mode may not use it (null: none under the threshold), and the check.
                val check = avoidedCheck ?: Avoided.Check("skipped-" + (Avoided.skip(plan) ?: "crow"), null, null, 0, plan.expanded, 0) // crow: no graph
                report["avoided"] = check.avoided?.json()
                report["avoidedCheck"] = check.json()
                // T276: the phone's guess of the route's kind (TripKinds), with the town share it rests on.
                report["tripKind"] = io.github.jasondorjeshort.dystopo.routing.TripKinds.of(plan).let { linkedMapOf("value" to it.kind.key, "reason" to it.reason.key, "townShare" to it.townShare?.let { s -> Math.round(s * 1000) / 1000.0 }, "threshold" to io.github.jasondorjeshort.dystopo.routing.TripKinds.threshold(plan.mode)) }
                // T102: the directions as text, each with the stretch it starts (P1 major, P2 normal, P3 minor).
                // T116: with the default level's "then" cues, as the phone's lists say them (Directions.cued).
                val u = if (style.units == "ft") ContourUnits.FEET else ContourUnits.METERS // the render's --units
                val cued = Directions.cued(plan.instructions)
                // T502: the card's grade line, the sheet's totals and stretches in words (`route.grades` holds the figures).
                if (io.github.jasondorjeshort.dystopo.routing.TrailGradeText.applies(plan.mode)) report["gradeText"] = io.github.jasondorjeshort.dystopo.routing.TrailGradeText.json(plan.grades, plan.mode, u)
                report["directions"] = linkedMapOf(
                    "count" to plan.instructions.size, "shown" to Directions.shown(plan.instructions).size,
                    "byPriority" to plan.instructions.groupingBy { "P${it.priority}" }.eachCount().toSortedMap(),
                    "thenCues" to cued.count { it.then != null },
                    // T476: instructions naming no way (the class word: "the road"), and the look-up's counters (null with --no-names).
                    "unnamed" to plan.instructions.count { it.name == null && it.wayClass != null },
                    "names" to lastNames?.json(),
                    "text" to cued.map { "P${it.priority} ${DirectionsText.of(it, plan.mode)}" + if (it.stretchM > 0) " (${UnitFormat.distance(it.stretchM, u)})" else "" },
                )
                report["trip"] = timings.time("trip") { TripCheck.run(plan, u) } // T108
                // Drawn as a track: a solid line with direction chevrons, start ring, end square and the elevation profile.
                val asTrack = Track(plan.route.id, plan.route.name, listOf(TrackSegment(plan.route.points.map { TrackPoint(it.lat, it.lon, it.ele) })))
                val doc = GpxDocument(tracks = listOf(asTrack))
                gpx?.let { f ->
                    f.absoluteFile.parentFile?.mkdirs()
                    f.writeText(Gpx.write(GpxDocument(routes = listOf(plan.route))), Charsets.UTF_8)
                    report["gpx"] = f.path
                }
                if (!noRender) report["render"] = render(doc, demFile, packFile, timings)
                report["timingsMs"] = timings.ms
                echo(pretty(report))
            }
        }
    }

    /** T476: the last plan's road-name lookup ([RoadNames]), for the report's `directions.names`. */
    private var lastNames: RoadNames? = null

    /**
     * T476: a lookup per plan over [packFile]'s own tiles at its deepest zoom (capped at 14) and below: an OpenMapTiles pack
     * names its roads in `transportation_name`; an outdoors pack has no such layer, so every lookup finds nothing.
     */
    private fun namesFrom(packFile: File): () -> RoadNameLookup? {
        val reader = RouteGraphs.reader(packFile)
        val maxZoom = minOf(14, reader.header.maxZoom)
        val tiles = RoadNameTiles { z, x, y -> if (z > maxZoom || z < reader.header.minZoom) null else synchronized(reader) { reader.tile(z, x, y) } }
        return { RoadNames(tiles, maxZoom = maxZoom).also { lastNames = it } }
    }

    /** T281 to T284: the `search` object: how the route was planned. */
    private fun searchJson(preference: DrivePreference, mode: String, fromLat: Double, fromLon: Double, minKm: Double?, overlay: DriveOverlay?, warmed: Map<String, Any?>?): Map<String, Any?> {
        val isDrive = TravelMode.of(mode) == TravelMode.DRIVE
        // T283: the driving side the drive search prices its turns with (looked up at the start; null for hike and bike).
        val side = if (isDrive) io.github.jasondorjeshort.dystopo.routing.DrivingSides.at(fromLat, fromLon).key else null
        return linkedMapOf(
            "prefer" to preference.key, "driveTurns" to preference.turns, "metric" to if (isDrive) preference.metric.key else null, // T284
            "fuelModel" to if (isDrive && preference.metric == DriveMetric.FUEL) FuelModel.DEFAULT.json() else null,
            "drivingSide" to side, "overlayMinKm" to minKm, "overlayWarm" to warmed, "overlay" to overlay?.json(),
            "busy" to if (isDrive) null else busyRoads.key, // T526
        )
    }

    /**
     * T284: the server's full warm-up of [archive] for [metric] ([DriveOverlay.warm]), its cell file written next to the
     * graph file ([graphFile]) as `<pack archive>-overlay.idx` or `-overlay-fuel.idx`.
     */
    private fun warm(overlay: DriveOverlay, archive: GraphTileArchive, tiled: TiledGraph, metric: DriveMetric, graphFile: File, packFile: File): Map<String, Any?> {
        val t0 = System.nanoTime()
        val w = overlay.warm(archive, metric) { x, y -> tiled.piece(0, x, y) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        val cellFile = File(graphFile.absoluteFile.parentFile, OverlayCellFile.fileNameFor(packFile.name, metric))
        w.file?.let { cellFile.writeBytes(it) }
        return linkedMapOf(
            "metric" to metric.key, "tiles" to archive.entries.size, "cells" to w.cells, "level2Cells" to w.level2Cells,
            "ms" to ms, "level1Ms" to w.level1Ms, "level2Ms" to w.level2Ms, "file" to cellFile.path.takeIf { w.file != null }, "bytes" to w.file?.size,
        )
    }

    /** T284: one drive of a synthetic fixture ([RouteFixture]) under `--prefer`, printed as a pack's route is (no PNG: no DEM). */
    private fun runFixture(file: File) {
        val fx = RouteFixture.load(file)
        val label = drive ?: throw UsageError("--drive <label> is required with --fixture (${fx.drives.keys.joinToString()})")
        val (a, b) = fx.drives[label] ?: throw UsageError("no drive '$label' in ${file.path} (${fx.drives.keys.joinToString()})")
        val preference = if (noTurns) DrivePreference.QUICK else DrivePreference.read(prefer)
        val timings = Timings()
        val minKm = overlayMinKm
        val overlay = minKm?.let { DriveOverlay(clock = { System.nanoTime() / 1_000_000 }) }
        val tiled = if (overlay == null || minKm == null) null else TiledGraph(listOf(GraphTileFile.open(GraphTileFile.encode(fx.graph))))
        fun router(p: DrivePreference): TileRouter = if (tiled == null || minKm == null) TileRouter(WholeGraph(fx.graph), driveTurns = p.turns, metric = p.metric, keepTrace = keepTrace)
            else TileRouter(tiled, overlay, driveTurns = p.turns, minDistanceM = minKm * 1000, metric = p.metric, keepTrace = keepTrace)
        val router = router(preference)
        val r = timings.time("route") { router.route(a.first, a.second, b.first, b.second, TravelMode.DRIVE, snap, label) }
        val report = linkedMapOf<String, Any?>("fixture" to file.path, "drive" to label, "graph" to fx.graph.json())
        report["search"] = searchJson(preference, "drive", a.first, a.second, minKm, overlay, null)
        val planOther = { p: DrivePreference -> router(p).route(a.first, a.second, b.first, b.second, TravelMode.DRIVE, snap, label) }
        if (r is RouteResult.Found && breakdown) breakdownInto(report, router, r.plan, timings, planOther)
        if (r is RouteResult.Found && profile) profileInto(report, router, r.plan, timings, planOther)
        when (r) {
            is RouteResult.Failed -> {
                report["route"] = null; report["failure"] = r.json(); report["timingsMs"] = timings.ms
                echo(pretty(report))
                throw ProgramResult(1)
            }
            is RouteResult.Found -> {
                report["route"] = r.plan.json(profileSamples = false)
                report["render"] = mapOf("skipped" to "a fixture has no DEM pack")
                report["timingsMs"] = timings.ms
                echo(pretty(report))
            }
        }
    }

    /**
     * T290: `breakdown`, [plan]'s cost table under its own preference; with `--against`, `against`: the other preference's
     * route ([planOther] plans it on the same graph), each route priced under both preferences, and the differences under
     * each (the other route less this one; `fuelSavedPercent` is this route's saving against the other).
     */
    private fun breakdownInto(report: MutableMap<String, Any?>, router: TileRouter, plan: PlannedRoute, timings: Timings, planOther: (DrivePreference) -> RouteResult) {
        val own = timings.time("breakdown") { router.price(plan) }
        // The table's sums against the plan's own figures, unrounded: (plan - table) / plan, each within 1e-6 when right.
        fun rel(p: Double?, t: Double): Double? = p?.let { if (it == 0.0) t else (it - t) / it }
        report["breakdown"] = own.json() + ("sumsAgainstPlan" to linkedMapOf(
            "timeS" to rel(plan.timeS, own.timeS), "turnCostS" to rel(plan.turnCostS, own.turnS), "cost" to rel(plan.cost, own.cost),
            "fuelIndex" to rel(plan.fuelIndex, own.fuelJ), "turns" to (plan.turns == own.turns), "points" to (plan.route.points.size == own.points),
        ))
        val other = DrivePreference.of(against) ?: return
        val r = timings.time("against") { planOther(other) }
        if (r !is RouteResult.Found) {
            report["against"] = linkedMapOf("prefer" to other.key, "failure" to (r as RouteResult.Failed).json())
            return
        }
        val o = r.plan
        val oRouter = o.trace!!.router
        val thisUnderOther = router.price(plan, other)
        val otherOwn = oRouter.price(o)
        val otherUnderThis = oRouter.price(o, own.preference)
        report["against"] = linkedMapOf(
            "prefer" to other.key,
            "route" to linkedMapOf(
                "distanceM" to PlannedRoute.r1(o.distanceM), "timeS" to Math.round(o.timeS), "cost" to PlannedRoute.r1(o.cost), "metric" to o.metric?.key,
                "fuelIndex" to o.fuelIndex?.let { Math.round(it) }, "turns" to o.turns, "turnCostS" to o.turnCostS?.let(PlannedRoute::r1),
                "points" to o.route.points.size, "sameLine" to (o.route.points == plan.route.points),
            ),
            // Under each preference: the other route less this one.
            "differences" to linkedMapOf(own.preference.key to RoutePrice.difference(own, otherUnderThis), other.key to RoutePrice.difference(thisUnderOther, otherOwn)),
            "thisUnderOther" to thisUnderOther.json(), "other" to otherOwn.json(), "otherUnderThis" to otherUnderThis.json(),
        )
    }

    /**
     * T291: `profile`, [plan]'s speed profile ([SpeedProfile]) under `--profile-limits`, beside the table model's time and
     * fuel (`table`: the plan's `timeS` and its fuel under the fuel model, edges and paid turns, as a least-fuel plan sums
     * it). The profile reads the route's table priced under least time, so its turns are priced whatever `--prefer` is.
     * Under a preference other than time, `againstTime`: the least-time route ([planOther] plans it), its table figures and
     * profile, and this route's fuel saving against it in percent by each model (negative when it uses more).
     */
    private fun profileInto(report: MutableMap<String, Any?>, router: TileRouter, plan: PlannedRoute, timings: Timings, planOther: (DrivePreference) -> RouteResult) {
        val limits = ProfileLimits.of(profileLimits)!!
        class Both(val tableTimeS: Double, val tableFuel: RoutePrice, val profile: SpeedProfile.Result)
        fun both(r: TileRouter, p: PlannedRoute): Both {
            val turns = r.price(p, DrivePreference.TIME)
            val pts = p.route.points
            val prof = SpeedProfile.of(turns, DoubleArray(pts.size) { pts[it].lat }, DoubleArray(pts.size) { pts[it].lon }, limits)
            return Both(p.timeS, r.price(p, DrivePreference.FUEL), prof)
        }
        fun tableJson(b: Both): Map<String, Any?> = linkedMapOf(
            "timeS" to PlannedRoute.r1(b.tableTimeS), "fuelJ" to Math.round(b.tableFuel.fuelJ),
            "edgeFuelJ" to Math.round(b.tableFuel.fuelJ - b.tableFuel.turnFuelJ), "turnFuelJ" to Math.round(b.tableFuel.turnFuelJ),
        )
        val own = timings.time("profile") { both(router, plan) }
        val out = linkedMapOf<String, Any?>("prefer" to plan.trace!!.preference.key, "table" to tableJson(own))
        out += own.profile.json()
        if (plan.trace!!.preference != DrivePreference.TIME) {
            val r = timings.time("profileAgainst") { planOther(DrivePreference.TIME) }
            if (r !is RouteResult.Found) {
                out["againstTime"] = linkedMapOf("failure" to (r as RouteResult.Failed).json())
            } else {
                val o = r.plan
                val other = timings.time("profileAgainst") { both(o.trace!!.router, o) }
                fun saved(mine: Double, theirs: Double): Double? = if (theirs > 0) Math.round(10000 * (1 - mine / theirs)) / 100.0 else null
                fun added(mine: Double, theirs: Double): Double? = if (theirs > 0) Math.round(10000 * (mine / theirs - 1)) / 100.0 else null
                val p = own.profile
                val q = other.profile
                out["againstTime"] = linkedMapOf(
                    "route" to linkedMapOf(
                        "distanceM" to PlannedRoute.r1(o.distanceM), "timeS" to Math.round(o.timeS), "turns" to o.turns,
                        "points" to o.route.points.size, "sameLine" to (o.route.points == plan.route.points),
                    ),
                    "table" to tableJson(other),
                    "profile" to q.json(),
                    // This route's fuel saving against the least-time route, percent, by each model.
                    "fuelSavedPercent" to linkedMapOf(
                        "table" to saved(own.tableFuel.fuelJ, other.tableFuel.fuelJ),
                        "tableEdgesOnly" to saved(own.tableFuel.fuelJ - own.tableFuel.turnFuelJ, other.tableFuel.fuelJ - other.tableFuel.turnFuelJ),
                        "profile" to saved(p.fuelJ, q.fuelJ), "profileClassKept" to saved(p.fuelKeptJ, q.fuelKeptJ),
                        "profileNetGrade" to saved(p.fuelNetGradeJ, q.fuelNetGradeJ),
                    ),
                    // The time it adds, percent.
                    "timeAddedPercent" to linkedMapOf(
                        "table" to added(own.tableTimeS, other.tableTimeS), "profile" to added(p.timeS, q.timeS), "profileNoWait" to added(p.integralS, q.integralS),
                    ),
                )
            }
        }
        report["profile"] = out
    }

    /** T290: `--price <gpx>`: the drive along the GPX's line under `--prefer` ([TileRouter.priceLine]); exit 1 when refused. */
    private fun runPrice(packFile: File, gpxFile: File) {
        val doc = Gpx.parse(gpxFile.readText(Charsets.UTF_8))
        val line = doc.routes.firstOrNull()?.points?.map { it.lat to it.lon }
            ?: doc.tracks.firstOrNull()?.segments?.flatMap { s -> s.points.map { it.lat to it.lon } }
            ?: throw UsageError("${gpxFile.path} has no route and no track")
        val timings = Timings()
        val (graph, info) = timings.time("graph") { RouteGraphs.openOrBuild(packFile, dem ?: RouteGraphs.defaultDem(packFile), graphFile) }
        val preference = if (noTurns) DrivePreference.QUICK else DrivePreference.read(prefer)
        val router = TileRouter(WholeGraph(graph), driveTurns = preference.turns, metric = preference.metric)
        val report = linkedMapOf<String, Any?>("pack" to packFile.path, "gpx" to gpxFile.path, "graph" to info, "linePoints" to line.size)
        report["search"] = searchJson(preference, "drive", line.first().first, line.first().second, null, null, null)
        val r = timings.time("price") { router.priceLine(line, preference) }
        when (r) {
            is LinePrice.Priced -> { report["steps"] = r.steps; report["price"] = r.price.json() }
            is LinePrice.Refused -> report["failure"] = r.json()
        }
        report["timingsMs"] = timings.ms
        echo(pretty(report))
        if (r is LinePrice.Refused) throw ProgramResult(1)
    }

    private fun render(doc: GpxDocument, demFile: File?, packFile: File, timings: Timings): Map<String, Any?> {
        if (demFile == null) return mapOf("skipped" to "no DEM pack (pass --dem)")
        val fit = TrackDrawing.fitBounds(doc.tracks, emptyList(), emptyList(), 0.15) ?: return mapOf("skipped" to "empty route")
        // At least 3:4 either way, so a route running north-south still shows the country beside it.
        val k = cos((fit.south + fit.north) / 2 * PI / 180)
        val wM = (fit.east - fit.west) * k
        val hM = fit.north - fit.south
        val box = when {
            wM < 0.75 * hM -> {
                val pad = (0.75 * hM / k - (fit.east - fit.west)) / 2
                BoundingBox(fit.west - pad, fit.south, fit.east + pad, fit.north)
            }
            hM < 0.75 * wM -> {
                val pad = (0.75 * wM - hM) / 2
                BoundingBox(fit.west, fit.south - pad, fit.east, fit.north + pad)
            }
            else -> fit
        }
        val zoom = zoomOption ?: GpxCommand.fitZoom(box, maxZoom = 15)
        val window = MercatorWindow.forBbox(box, zoom)
        val pyramid = RouteGraphs.pyramid(demFile)
        val grid = timings.time("demWindow") { pyramid.window(zoom, window.x0, window.y0, window.width, window.height) }
        val (map, _, _, osm) = MapRenderer.render(grid, zoom, style, timings, window = window)
        val overlay = GpxOverlay(window, style.textScale, 110.0)
        val image = timings.time("drawRoute") { overlay.draw(map, doc, 150) }
        val outFile = out ?: File("out/route-${PackNames.parse(packFile.name)?.pack ?: packFile.nameWithoutExtension}.png")
        timings.time("writePng") {
            outFile.absoluteFile.parentFile?.mkdirs()
            ImageIO.write(image, "png", outFile)
        }
        return linkedMapOf(
            "output" to outFile.path, "zoom" to zoom, "widthPx" to image.width, "heightPx" to image.height,
            "bbox" to listOf(box.west, box.south, box.east, box.north), "osmTiles" to osm?.tiles,
            "routePoints" to overlay.stats.trackPoints, "profileSamples" to overlay.stats.profileSamples, "pointsOutside" to overlay.stats.pointsOutside,
        )
    }

    /** T433: `--coarse` ([CoarseRoute]); exit 1 when no route. */
    private fun runCoarse() {
        if (mode != "drive" && mode != "hike") throw UsageError("--coarse plans drives")
        val (fromLat, fromLon) = latLon(from ?: throw UsageError("--from lat,lon is required"), "--from")
        val (toLat, toLon) = latLon(to ?: throw UsageError("--to lat,lon is required"), "--to")
        val snapM = if (snap == Router.DEFAULT_SNAP_M) 25_000.0 else snap
        val png = if (noRender) null else out ?: File("out/route-coarse.png")
        val (report, found) = try {
            CoarseRoute.run(fromLat, fromLon, toLat, toLon, coarseBox, refKm, snapM, png)
        } catch (e: IllegalArgumentException) {
            throw UsageError(e.message ?: "bad --box")
        }
        echo(pretty(report))
        if (!found) throw ProgramResult(1)
    }

    /** T435: `--tour` ([RouteTour]); exit 1 when it does not pass. */
    private fun runTour() {
        val (report, passed) = RouteTour.run(if (noRender) null else out ?: File("out/route-tour.png"))
        echo(pretty(report))
        if (!passed) throw ProgramResult(1)
    }

    // T504
    /**
     * `--loop` ([io.github.jasondorjeshort.dystopo.routing.LoopPlanner]): up to three round trips from `--from` for
     * `--minutes` or `--km`, planned as the phone plans (the graph file's tiles, its 600,000-settle budget), ranked by
     * ground over 30 degrees along each from the DEM at z14. Prints `loop` (each loop's distance, time, climb, reused
     * share, exposure, via names, settles and memory; every try with why it was not kept; the search's totals),
     * `lines` (one per loop), `heap` (the JVM heap over the planning), `phone` (the peak leg against the phone's budget)
     * and writes one PNG with the loops in distinct colours. Exit 1 with no loop.
     */
    private fun runLoop() {
        val packFile = pack ?: throw UsageError("--pack is required")
        val travel = TravelMode.of(mode)
        if (travel != TravelMode.HIKE && travel != TravelMode.BIKE) throw UsageError("--loop plans on foot or by bike: --mode hike or bike")
        if (to != null) throw UsageError("--loop starts and ends at --from: leave out --to")
        val mins = minutes
        val kms = km
        val target = when {
            (mins == null) == (kms == null) -> throw UsageError("--loop needs one of --minutes N or --km N")
            mins != null -> io.github.jasondorjeshort.dystopo.routing.LoopPlanner.Target.Time(mins * 60)
            else -> io.github.jasondorjeshort.dystopo.routing.LoopPlanner.Target.Distance(kms!! * 1000)
        }
        if (target.value <= 0) throw UsageError("the target must be more than zero")
        val (lat, lon) = latLon(from ?: throw UsageError("--from lat,lon is required"), "--from")
        val timings = Timings()
        val demFile = dem ?: RouteGraphs.defaultDem(packFile)
        val (_, info) = timings.time("graph") { RouteGraphs.openOrBuild(packFile, demFile, graphFile) }
        // As the phone: the graph file's tiles read as the search reaches them, the phone's settle budget.
        val tiled = timings.time("open") { TiledGraph(listOf(GraphTileFile.open(File(info["file"] as String).readBytes()))) }
        val router = TileRouter(tiled, maxSettled = PartitionedRoute.PHONE_MAX_SETTLED, roadNames = if (noNames) null else namesFrom(packFile), busy = busyRoads) // T526
        val params = io.github.jasondorjeshort.dystopo.routing.ExposureParams()
        val sampler = demFile?.let { DemElevation(RouteGraphs.pyramid(it), zoom = params.zoom) }
        val planner = io.github.jasondorjeshort.dystopo.routing.LoopPlanner(router, sampler, clock = { System.currentTimeMillis() })
        val (result, heap) = HeapWatch.around { timings.time("loop") { planner.plan(lat, lon, travel, target, if (name == "Route") "Loop" else name) } }
        val u = if (style.units == "ft") ContourUnits.FEET else ContourUnits.METERS
        val report = linkedMapOf<String, Any?>("pack" to packFile.path, "dem" to demFile?.path, "graph" to info, "from" to listOf(lat, lon), "busy" to busyRoads.key) // T526
        report["loop"] = result.json()
        report["lines"] = result.loops.map { c ->
            val p = c.plan!!
            "${c.rank}. ${UnitFormat.distance(p.distanceM, u)}, ${PlannedRoute.hm(p.timeS)}" +
                (p.ascentM?.let { ", +${UnitFormat.elevation(it, u)}" } ?: "") +
                ", ${Math.round((c.reusedShare ?: 0.0) * 100)} % reused" +
                (c.over30M?.let { ", ${UnitFormat.distance(it, u)} over 30 degrees" } ?: "") +
                (if (p.via.isNotEmpty()) ", via " + p.via.take(3).joinToString(", ") { it.first } else "")
        }
        report["heap"] = heap
        val budgetBytes = PartitionedRoute.PHONE_MAX_SETTLED * SEARCH_BYTES_PER_NODE
        report["phone"] = linkedMapOf(
            "maxSettled" to PartitionedRoute.PHONE_MAX_SETTLED, "peakLegSettled" to result.peakLegSettled,
            "peakLegShare" to Math.round(result.peakLegSettled * 1000.0 / PartitionedRoute.PHONE_MAX_SETTLED) / 1000.0,
            "searchBytesAtBudget" to budgetBytes, "peakSearchBytes" to result.peakSearchBytes, "peakGraphBytes" to result.peakGraphBytes,
            "note" to "the legs search one at a time: the peak is one leg's search state (42 bytes a node of the tiles it touched) plus the tiles it read",
        )
        if (!noRender && result.loops.isNotEmpty() && demFile != null) report["render"] = renderLoops(result.loops.map { it.plan!! }, lat, lon, demFile, packFile, timings)
        else if (!noRender) report["render"] = mapOf("skipped" to if (demFile == null) "no DEM pack (pass --dem)" else "no loop")
        report["timingsMs"] = timings.ms
        echo(pretty(report))
        if (result.loops.isEmpty()) throw ProgramResult(1)
    }

    /** T504: the loops over the DEM's terrain, the first drawn last and thinnest (on top), each in its colour, with a key. */
    private fun renderLoops(plans: List<PlannedRoute>, lat: Double, lon: Double, demFile: File, packFile: File, timings: Timings): Map<String, Any?> {
        val tracks = plans.map { p -> Track(p.route.id, p.route.name, listOf(TrackSegment(p.route.points.map { TrackPoint(it.lat, it.lon, it.ele) }))) }
        val fit = TrackDrawing.fitBounds(tracks, emptyList(), emptyList(), 0.12) ?: return mapOf("skipped" to "empty loops")
        val box = squarish(fit)
        val zoom = zoomOption ?: GpxCommand.fitZoom(box, maxZoom = 15)
        val window = MercatorWindow.forBbox(box, zoom)
        val pyramid = RouteGraphs.pyramid(demFile)
        val grid = timings.time("demWindow") { pyramid.window(zoom, window.x0, window.y0, window.width, window.height) }
        val (map, _, _, _) = MapRenderer.render(grid, zoom, style, timings, window = window)
        val proj = GpxOverlay(window, style.textScale, 110.0)
        val image = java.awt.image.BufferedImage(map.width, map.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(map, 0, 0, null)
        var outside = 0
        val paths = plans.map { plan ->
            java.awt.geom.Path2D.Double().also { path ->
                plan.route.points.forEachIndexed { k, p ->
                    val x = proj.x(p.lon); val y = proj.y(p.lat)
                    if (x < 0 || y < 0 || x >= map.width || y >= map.height) outside++
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
            }
        }
        // Every casing under every colour; then the colours widest first, so a shared trail shows each loop as a stripe.
        fun width(i: Int) = 3.5f + 3f * i
        for (i in paths.indices.reversed()) {
            g.color = java.awt.Color(255, 255, 255, 220)
            g.stroke = java.awt.BasicStroke(width(i) + 3f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
            g.draw(paths[i])
        }
        for (i in paths.indices.reversed()) {
            g.color = LOOP_COLOURS[i % LOOP_COLOURS.size]
            g.stroke = java.awt.BasicStroke(width(i), java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
            g.draw(paths[i])
        }
        // The start: a ring.
        val sx = proj.x(lon); val sy = proj.y(lat)
        g.color = java.awt.Color.WHITE
        g.stroke = java.awt.BasicStroke(5f)
        g.draw(java.awt.geom.Ellipse2D.Double(sx - 9, sy - 9, 18.0, 18.0))
        g.color = java.awt.Color(0x1e, 0x9e, 0x3e)
        g.stroke = java.awt.BasicStroke(3f)
        g.draw(java.awt.geom.Ellipse2D.Double(sx - 9, sy - 9, 18.0, 18.0))
        // The key: each loop's colour, rank and distance.
        val font = AwtTextMeasurer.font(12.0 * style.textScale)
        g.font = font
        val fm = g.fontMetrics
        val rows = plans.mapIndexed { i, p -> "${i + 1}  ${UnitFormat.distance(p.distanceM, ContourUnits.METERS)}, ${PlannedRoute.hm(p.timeS)}" }
        val rowH = fm.height + 4
        val boxW = 34 + rows.maxOf { fm.stringWidth(it) } + 10
        g.color = java.awt.Color(255, 255, 255, 225)
        g.fillRect(8, 8, boxW, rowH * rows.size + 8)
        rows.forEachIndexed { i, s ->
            val y = 12 + i * rowH
            g.color = LOOP_COLOURS[i % LOOP_COLOURS.size]
            g.fillRect(14, y + 3, 20, rowH - 8)
            g.color = java.awt.Color(0x1f, 0x1a, 0x17)
            g.drawString(s, 40, y + fm.ascent)
        }
        g.dispose()
        val outFile = out ?: File("out/route-loop-${PackNames.parse(packFile.name)?.pack ?: packFile.nameWithoutExtension}.png")
        timings.time("writePng") {
            outFile.absoluteFile.parentFile?.mkdirs()
            ImageIO.write(image, "png", outFile)
        }
        return linkedMapOf(
            "output" to outFile.path, "zoom" to zoom, "widthPx" to image.width, "heightPx" to image.height,
            "bbox" to listOf(box.west, box.south, box.east, box.north), "loops" to plans.size,
            "colours" to LOOP_COLOURS.take(plans.size).map { "#%02x%02x%02x".format(it.red, it.green, it.blue) }, "pointsOutside" to outside,
        )
    }

    /** At least 3:4 either way, so a route running north-south still shows the country beside it. */
    private fun squarish(fit: BoundingBox): BoundingBox {
        val k = cos((fit.south + fit.north) / 2 * PI / 180)
        val wM = (fit.east - fit.west) * k
        val hM = fit.north - fit.south
        return when {
            wM < 0.75 * hM -> {
                val pad = (0.75 * hM / k - (fit.east - fit.west)) / 2
                BoundingBox(fit.west - pad, fit.south, fit.east + pad, fit.north)
            }
            hM < 0.75 * wM -> {
                val pad = (0.75 * wM - hM) / 2
                BoundingBox(fit.west, fit.south - pad, fit.east, fit.north + pad)
            }
            else -> fit
        }
    }
    // end T504

    internal fun say(text: String) = echo(text) // T456

    private fun latLon(s: String, opt: String): Pair<Double, Double> {
        val parts = s.split(',').map { it.trim().toDoubleOrNull() }
        val lat = parts.getOrNull(0)
        val lon = parts.getOrNull(1)
        if (parts.size != 2 || lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) throw UsageError("$opt must be lat,lon in degrees")
        return lat to lon
    }
}

/**
 * T108: a planned route through a phone's life as a trip: kept with its directions (the phone's Keep, [RoutePath.planned]
 * and [SavedDirections]) in one store, a sync round to a second store (a bundle encoded, gzipped and decoded, as a push
 * carries it), and loaded there with no graph. Both stores are [SqlTrackStore] over in-memory SQLite, as
 * `sync-sim --store sql` runs them.
 */
internal object TripCheck {
    fun run(plan: io.github.jasondorjeshort.dystopo.routing.PlannedRoute, units: ContourUnits): Map<String, Any?> {
        val now = System.currentTimeMillis()
        fun store(device: String): SqlTrackStore =
            SqlTrackStore(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), TrackDb.Schema), { now }) { device }
        val phone = store("00000000-0000-4000-8000-0000000000a1")
        val other = store("00000000-0000-4000-8000-0000000000b2")
        val path = RoutePath.planned(plan.route.points, plan.mode.label, plan.timeS)
        val saved = SavedDirections.of(plan.instructions, path)
        phone.putRoutePlan(RoutePlan(plan.route.id, plan.route.name, path, type = plan.mode.label, description = plan.route.description, directions = saved), now)
        val bundle = phone.bundle()
        val wire = Gzip.compress(bundle.encode())
        val applied = other.apply(Bundle.decode(Gzip.decompress(wire)), now)
        val loaded = other.routePlan(plan.route.id)
        val list = loaded?.savedDirections
        fun text(l: List<io.github.jasondorjeshort.dystopo.routing.Instruction>) = // T116: with their "then" cues, as `directions` lists them
            Directions.cued(l).map { "P${it.priority} ${DirectionsText.of(it, plan.mode)}" + if (it.stretchM > 0) " (${UnitFormat.distance(it.stretchM, units)})" else "" }
        val field = RouteDirections.encode(saved)
        return linkedMapOf(
            "id" to plan.route.id, "savedCount" to saved.list.size, "loadedCount" to list?.size,
            "same" to (list == saved.list && list != null), "sameText" to (list != null && text(list) == text(plan.instructions)),
            "pathSame" to (loaded?.path == path), "ops" to bundle.ops.size, "applied" to applied.applied,
            "bundleBytes" to wire.size, "directionsFieldChars" to field?.length,
            "text" to list?.let { text(it) },
        )
    }
}

/**
 * T476: an OpenMapTiles-schema vector pack (`<name>-outdoors.pmtiles`, `dystopo:profile` openmaptiles) of an area of
 * areas.json or a box, z0 to 14, from the public source's tiles ([LiveTiles.openFreeMap]: the tile cache first, a missing
 * tile fetched one request at a time with the devtool's User-Agent), as the server's `POST /build` writes one without its
 * DEM: the drives `route` plans on it name their roads from its `transportation_name` layer, not from the graph.
 */
class RouteOmtPackCommand : CliktCommand(name = "omt-pack") {
    override fun help(context: Context) = "Write an OpenMapTiles-schema vector pack of an area from the public source's tiles through the tile cache (T476)."

    private val area by option("--area", help = "Area name from areas.json")
    private val bbox by option("--bbox", help = "west,south,east,north (instead of --area)")
    private val maxZoom by option("--max-zoom", help = "Deepest zoom (at most 14)").int().restrictTo(0..14).default(14)
    private val out by option("--out", help = "The pack (default out/<area>omt-outdoors.pmtiles)").file()

    override fun run() {
        val (name, box) = Areas.resolve(area, bbox)
        val label = (name ?: "bbox").replace("-", "")
        val file = out ?: File("out", "${label}omt-outdoors.pmtiles")
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        val t0 = System.nanoTime()
        val (build, tileJson) = live.openFreeMapTileJson()
        val writer = io.github.jasondorjeshort.dystopo.packs.OsmPackWriter(Gzip.compress)
        var fetched = 0
        var tiles = 0
        for (z in 0..maxZoom) for (t in io.github.jasondorjeshort.dystopo.geo.WebMercator.tilesCovering(box, z)) {
            val tile = live.openFreeMap(t.z, t.x, t.y)
            if (!tile.cached) fetched++
            tiles++
            writer.add(t.z, t.x, t.y, tile.bytes)
        }
        val registry = io.github.jasondorjeshort.dystopo.sources.SourceRegistry.builtIn
        val ids = registry.ordered(LiveTiles.OSM_REGISTRY_IDS)
        val meta = io.github.jasondorjeshort.dystopo.packs.OsmPackMetadata(
            name = file.name.removeSuffix(".pmtiles"), bounds = TileSets.geoJsonBounds(box), minZoom = 0, maxZoom = maxZoom,
            vectorLayers = io.github.jasondorjeshort.dystopo.packs.OsmPackWriter.vectorLayers(tileJson),
            attribution = registry.attribution(ids), attributionHtml = registry.attributionHtml(ids), provenance = ids,
            license = registry.getValue("osm").license, sourceBuild = build,
        )
        file.absoluteFile.parentFile?.mkdirs()
        java.io.BufferedOutputStream(file.outputStream(), 1 shl 16).use { os -> writer.finish(io.github.jasondorjeshort.dystopo.pmtiles.ByteSink { os.write(it) }, meta) }
        echo(pretty(linkedMapOf("pack" to file.path, "area" to name, "build" to build, "tiles" to tiles, "written" to writer.tiles, "fetched" to fetched,
            "bytes" to file.length(), "ms" to (System.nanoTime() - t0) / 1_000_000)))
    }
}

class RouteBuildCommand : CliktCommand(name = "build") {
    override fun help(context: Context) = "Build (or rebuild) a pack's routing graph and report size, timings and counters."

    private val pack by option("--pack", help = "Vector PMTiles pack").file(mustExist = true, canBeDir = false).required()
    private val dem by option("--dem", help = "DEM pack (default: <name>-dem.pmtiles next to --pack; none: no elevation)").file(mustExist = true, canBeDir = false)
    private val out by option("--out", help = "Graph file (default: <archive name>-graph.idx next to the pack, e.g. rainier-outdoors-graph.idx)").file()

    override fun run() {
        val (graph, info) = RouteGraphs.build(pack, dem ?: RouteGraphs.defaultDem(pack), out ?: RouteGraphs.defaultFile(pack))
        echo(pretty(info + ("summary" to graph.json()) + ("networks" to RouteGraphs.networks(graph, 6)) + ("driveStates" to RouteGraphs.driveStates(graph))))
    }
}

internal object RouteGraphs {
    fun defaultFile(pack: File): File = File(pack.absoluteFile.parentFile, RoutingGraph.fileNameFor(pack.name))

    fun defaultDem(pack: File): File? {
        val name = PackNames.parse(pack.name)?.pack ?: return null
        return File(pack.absoluteFile.parentFile, PackNames.fileName(name, PackRole.DEM)).takeIf { it.isFile }
    }

    /** The [n] largest connected networks: km of line and one node in each (a point to route to or from). */
    fun networks(g: RoutingGraph, n: Int): List<Map<String, Any?>> {
        val sample = HashMap<Int, Int>()
        for (v in 0 until g.nodeCount) sample.putIfAbsent(g.component[v], v)
        return g.componentLengthM.withIndex().sortedByDescending { it.value }.take(n).map { (c, m) ->
            val v = sample.getValue(c)
            linkedMapOf("network" to c, "km" to Router.km(m), "node" to listOf(g.nodeLat[v] / 1e6, g.nodeLon[v] / 1e6))
        }
    }

    /**
     * T281 (ADR 0062 Decision 6): the drive search's states per junction on this graph: the directed edges a car may
     * travel (a two-way road counts twice, a one-way once) over the nodes a car may reach (any drivable edge at them).
     * [Router.DRIVE_STATES_PER_JUNCTION] is this factor on the public packs, rounded up.
     */
    fun driveStates(g: RoutingGraph): Map<String, Any?> {
        val model = io.github.jasondorjeshort.dystopo.routing.CostModel(TravelMode.DRIVE)
        val driveNode = BooleanArray(g.nodeCount)
        var directed = 0L
        for (e in 0 until g.edgeCount) {
            if (!model.usable(g, e)) continue
            driveNode[g.edgeFrom[e]] = true; driveNode[g.edgeTo[e]] = true
            if (model.allows(g, e, true)) directed++
            if (model.allows(g, e, false)) directed++
        }
        val nodes = driveNode.count { it }
        return linkedMapOf(
            "driveNodes" to nodes, "directedDriveEdges" to directed,
            "statesPerJunction" to if (nodes == 0) null else Math.round(directed * 1000.0 / nodes) / 1000.0,
            "factorUsed" to Router.DRIVE_STATES_PER_JUNCTION,
        )
    }

    fun reader(file: File): PmtilesReader = PmtilesReader.open(FileRangeSource(file), Gzip.decompressors)

    private val decoder = demDecoder

    /** [deepestOnly] (T577): no shallower tile stands in for a missing one, as in a routing piece's heights. */
    fun pyramid(dem: File, cacheTiles: Int = 256, deepestOnly: Boolean = false): DemPyramid {
        val r = reader(dem)
        val h = r.header
        return DemPyramid(if (deepestOnly) minOf(h.maxZoom, PieceKey.MAX_HEIGHT_ZOOM) else h.minZoom, h.maxZoom, decoder, cacheTiles) { z, x, y -> synchronized(r) { r.tile(z, x, y) } }
    }

    fun demFingerprint(dem: File?): String = dem?.let { RoutingGraphBuilder.fingerprint(reader(it).header) }.orEmpty()

    /** Builds the graph for [pack] (elevation from [dem]) into [out]; returns it with a report. */
    fun build(pack: File, dem: File?, out: File): Pair<RoutingGraph, Map<String, Any?>> {
        try {
            val t0 = System.nanoTime()
            // A small cache, as on the phone: the builder samples in tile order.
            val pyramid = dem?.let { pyramid(it, cacheTiles = 32) }
            val sampler = pyramid?.let { DemElevation(it) }
            val builder = RoutingGraphBuilder(sampler, demFingerprint(dem)).withClock { System.nanoTime() / 1_000_000 }
            val graph = builder.build(reader(pack), pack.name, System.currentTimeMillis())
            val t1 = System.nanoTime()
            val bytes = io.github.jasondorjeshort.dystopo.routing.GraphTileFile.encode(graph) // T76: the tiled graph file
            out.absoluteFile.parentFile?.mkdirs()
            out.writeBytes(bytes)
            val t2 = System.nanoTime()
            return graph to linkedMapOf(
                "pack" to pack.path, "dem" to dem?.path, "file" to out.path, "action" to "built", "bytes" to bytes.size,
                "buildMs" to (t1 - t0) / 1_000_000, "writeMs" to (t2 - t1) / 1_000_000,
                "demTilesDecoded" to pyramid?.tilesDecoded, "elevationZoom" to sampler?.zoom,
                "stats" to builder.stats!!.json(),
            )
        } catch (e: IllegalArgumentException) {
            throw CliktError("routing graph build failed for ${pack.path}: ${e.message}", statusCode = 1)
        }
    }

    /** Opens the graph next to [pack] (or [file]); builds it first when missing, unreadable or stale. */
    fun openOrBuild(pack: File, dem: File?, file: File?): Pair<RoutingGraph, Map<String, Any?>> {
        val f = file ?: defaultFile(pack)
        val fingerprint = RoutingGraphBuilder.fingerprint(reader(pack).header)
        val demFp = demFingerprint(dem)
        var reason = "missing"
        if (f.isFile) {
            val t0 = System.nanoTime()
            val g = runCatching { io.github.jasondorjeshort.dystopo.routing.GraphTileFile.open(f.readBytes()).whole() }
            val ms = (System.nanoTime() - t0) / 1_000_000
            g.onSuccess {
                if (it.source.fingerprint == fingerprint && it.source.demFingerprint == demFp) {
                    return it to linkedMapOf("file" to f.path, "action" to "loaded", "bytes" to f.length(), "loadMs" to ms)
                }
            }
            reason = g.exceptionOrNull()?.message ?: "stale (pack changed)"
        }
        val (g, info) = build(pack, dem, f)
        return g to (info + ("rebuildReason" to reason))
    }
}

private fun pretty(value: Any?): String = reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(value)))

/**
 * T284: a synthetic road network for devtool `route --fixture` (ADR 0063: no public drive need differ between least time
 * and least fuel, so the committed fixture shows that they can). JSON: `baseM` (the ground's height), `hills` (each
 * `lat`, `lon`, `heightM`, `radiusM`: a smooth bump, `heightM x (1 + cos(pi d / radiusM)) / 2` within the radius), `lines`
 * (each `class`, optional `name`, `maxspeed`, `surface`, `oneway`, and `points` as [lat, lon]) and `drives` (each `label`,
 * `from` and `to` as [lat, lon]). The graph is built as a pack's is, its heights sampled from the hills.
 */
internal object RouteFixture {
    class Fixture(val graph: RoutingGraph, val drives: Map<String, Pair<Pair<Double, Double>, Pair<Double, Double>>>)

    fun load(file: File): Fixture {
        val root = MiniJson.parseObject(file.readText())
        fun num(v: Any?, what: String): Double = (v as? Number)?.toDouble() ?: throw CliktError("${file.path}: $what must be a number")
        fun point(v: Any?, what: String): Pair<Double, Double> {
            val l = v as? List<*> ?: throw CliktError("${file.path}: $what must be [lat, lon]")
            return num(l.getOrNull(0), what) to num(l.getOrNull(1), what)
        }
        val base = (root["baseM"] as? Number)?.toDouble() ?: 0.0
        val hills = (root["hills"] as? List<*> ?: emptyList<Any?>()).map { h ->
            val m = h as? Map<*, *> ?: throw CliktError("${file.path}: a hill must be an object")
            doubleArrayOf(num(m["lat"], "hill lat"), num(m["lon"], "hill lon"), num(m["heightM"], "hill heightM"), num(m["radiusM"], "hill radiusM"))
        }
        val sampler = ElevationSampler { lat, lon ->
            base + hills.sumOf { h ->
                val d = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, h[0], h[1])
                if (d >= h[3]) 0.0 else h[2] * (1 + cos(PI * d / h[3])) / 2
            }
        }
        val lines = (root["lines"] as? List<*> ?: throw CliktError("${file.path}: lines required")).map { l ->
            val m = l as? Map<*, *> ?: throw CliktError("${file.path}: a line must be an object")
            val cls = WayClass.entries.firstOrNull { it.label == m["class"] } ?: throw CliktError("${file.path}: unknown class ${m["class"]}")
            val attrs = WayAttrs(
                cls, Surface.of((m["surface"] as? String) ?: "paved"), flags = if (m["oneway"] == true) WayAttrs.ONEWAY else 0,
                name = m["name"] as? String, maxspeedKmh = (m["maxspeed"] as? Number)?.toInt() ?: 0,
            )
            val pts = (m["points"] as? List<*> ?: throw CliktError("${file.path}: a line needs points")).map { point(it, "a line point") }
            WayLine.of(attrs, *pts.toTypedArray())
        }
        val source = GraphSource("fixture-${file.nameWithoutExtension}.pmtiles", "fixture", "fixture", 14, 0, drive = true)
        val graph = RoutingGraphBuilder(sampler, "fixture").build(lines, source)
        val drives = LinkedHashMap<String, Pair<Pair<Double, Double>, Pair<Double, Double>>>()
        for (d in root["drives"] as? List<*> ?: emptyList<Any?>()) {
            val m = d as? Map<*, *> ?: continue
            drives[m["label"] as? String ?: continue] = point(m["from"], "a drive's from") to point(m["to"], "a drive's to")
        }
        return Fixture(graph, drives)
    }
}

// T456 (ADR 0049 C, proposal 0081): `route --partitioned`, the graph built one z11 partition at a time.
/**
 * `route --partitioned` builds the graph of a pack (`--pack`) or of an area's z14 tiles from the public source
 * (`--area`/`--bbox`, through the tile cache, fetched once where missing) one z11 partition at a time with
 * [io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild]: a staging file (`<label>.staging`, one record per
 * partition, resumed after its last whole record; `--stop-after` interrupts) and the graph file `<label>-graph.idx` in
 * `--part-dir`. The report: the input (tiles, fetched), the build (partitions, time, the one-pass order, joins), every
 * partition's `peakHeapBytes` (the JVM heap sampled through its build; run the installed devtool with `-Xmx576m` as the
 * phone's proxy) and the densest partition. `--one-pass` builds the one-pass file too and compares them byte for byte;
 * `--from`/`--to` plan the route on each. `--measure` builds every partition alone (proposal 0081's B; `parts/<x>-<y>-graph.idx`)
 * and reports `twins` (the borders between them), `seam` (rule (iii): each partition's western half held at z14, the rest
 * from z13 cut to the z14 squares), `approxBytes` and `settle` (drives at `--settle-km` crow distances from five points of
 * the box, each with the node search and the drive search, settles counted up to `--settle-max`).
 */
internal object PartitionedRoute {
    class Options(
        val pack: File?, val dem: File?, val area: String?, val bbox: String?, val dir: File?, val onePass: Boolean, val stopAfter: Int?,
        val measure: Boolean, val seamSample: Int?, val settleKm: String, val settleMax: Int,
        val from: Pair<Double, Double>?, val to: Pair<Double, Double>?, val mode: TravelMode, val snap: Double,
        val pieces: Boolean = false, val tilesDir: File? = null, val againstTiles: File? = null, // T577
    )

    /** The tiles to build from: a pack's deepest zoom (to z14) or an area's z14 tiles from the public source. */
    internal class Source(
        val label: String, val kind: String, val z: Int, val ids: List<Long>, val midLat: Double, val source: GraphSource,
        val openMapTiles: Boolean, val read: (Int, Int, Int) -> ByteArray?, val idsAt: (Int) -> List<Long>, val info: Map<String, Any?>,
        val box: io.github.jasondorjeshort.dystopo.geo.BoundingBox,
        /** Tiles fetched from the public source so far (an area; a pack fetches nothing). */
        val fetched: () -> Int = { 0 },
    )

    fun run(cmd: RouteCommand, o: Options) {
        val t0 = System.nanoTime()
        val demFile = o.dem ?: o.pack?.let { RouteGraphs.defaultDem(it) }
        val demFp = RouteGraphs.demFingerprint(demFile)
        val sampler = demFile?.let { DemElevation(RouteGraphs.pyramid(it, cacheTiles = 32, deepestOnly = o.pieces)) }
        val builtAt = System.currentTimeMillis()
        val src = source(o, demFp, builtAt)
        val dir = (o.dir ?: File("out/partitioned-${src.label}")).absoluteFile.also { it.mkdirs() }
        val report = linkedMapOf<String, Any?>("input" to src.info + linkedMapOf("dem" to demFile?.path, "jvmMaxHeapBytes" to Runtime.getRuntime().maxMemory()))
        val clock = { System.nanoTime() / 1_000_000 }
        val around: (() -> Unit) -> Map<String, Any?> = { block ->
            val (_, h) = HeapWatch.around(block)
            linkedMapOf("peakHeapBytes" to h["peakBytes"], "heapGrowthBytes" to h["growthBytes"], "heapStartBytes" to h["startBytes"])
        }
        val stagingFile = File(dir, "${src.label}.staging")
        val outFile = File(dir, "${src.label}-graph.idx")
        val tmp = File(dir, "${src.label}-graph.idx.tmp")
        val staging = FileGraphStaging(stagingFile)
        val input = PartitionedGraphBuild.Input(src.z, src.ids, src.midLat, src.source, src.openMapTiles, src.read)
        val tb = System.nanoTime()
        val result = java.io.BufferedOutputStream(java.io.FileOutputStream(tmp)).use { os ->
            PartitionedGraphBuild(sampler, demFp, clock, around).build(input, staging, io.github.jasondorjeshort.dystopo.pmtiles.ByteSink { os.write(it) }, o.stopAfter ?: Int.MAX_VALUE)
        }
        val buildMs = (System.nanoTime() - tb) / 1_000_000
        if (result.complete) {
            java.nio.file.Files.move(tmp.toPath(), outFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            staging.close(); stagingFile.delete()
        } else { tmp.delete(); staging.close() }
        val reps = result.reports
        val peaks = reps.mapNotNull { (it.extra["peakHeapBytes"] as? Long) }.sorted()
        val densest = reps.maxByOrNull { it.inputVertices }
        fun partJson(r: PartitionedGraphBuild.PartReport) = r.json() + linkedMapOf(
            "estimateBytes" to RoutingGraphBuilder.estimatePeakBytes(r.inputVertices.toLong()),
            "box" to partBox(r.x, r.y),
        )
        report["build"] = result.json() + linkedMapOf(
            "file" to outFile.path.takeIf { result.complete }, "buildMs" to buildMs, "stagingFile" to stagingFile.path,
            "stagingKept" to !result.complete,
            "peakHeapBytes" to if (peaks.isEmpty()) null else linkedMapOf("max" to peaks.last(), "median" to peaks[peaks.size / 2], "p90" to peaks[minOf(peaks.size - 1, peaks.size * 9 / 10)], "partitionsMeasured" to peaks.size),
        )
        report["densest"] = densest?.let { partJson(it) }
        val listFile = File(dir, "${src.label}-partitions.json")
        listFile.writeText(prettyJson(reps.map { partJson(it) }))
        report["partitions"] = if (reps.size <= 64) reps.map { it.json() } else linkedMapOf("file" to listFile.path, "topByPeakHeap" to reps.sortedByDescending { (it.extra["peakHeapBytes"] as? Long) ?: 0L }.take(10).map { it.json() })
        var onePassFile: File? = null
        if (o.onePass && result.complete) {
            val builder = RoutingGraphBuilder(sampler, demFp).withClock(clock)
            val (g, heap) = HeapWatch.around {
                if (src.kind == "pack") builder.build(RouteGraphs.reader(o.pack!!), o.pack.name, builtAt)
                else builder.build(src.z, src.ids, src.midLat, src.source.file, src.source.fingerprint, builtAt, src.openMapTiles, src.read)
            }
            val enc = GraphTileFile.encode(g)
            onePassFile = File(dir, "${src.label}-onepass-graph.idx").also { it.writeBytes(enc) }
            val mine = outFile.readBytes()
            val diff = (0 until minOf(mine.size, enc.size)).firstOrNull { mine[it] != enc[it] } ?: if (mine.size != enc.size) minOf(mine.size, enc.size) else null
            report["onePass"] = linkedMapOf(
                "file" to onePassFile.path, "bytes" to enc.size, "buildMs" to heap["ms"], "peakHeapBytes" to heap["peakBytes"], "heapGrowthBytes" to heap["growthBytes"],
                "nodes" to g.nodeCount, "edges" to g.edgeCount, "identical" to (diff == null), "firstDifferenceAt" to diff,
                "estimateBytes" to builder.stats?.inputVertices?.let { RoutingGraphBuilder.estimatePeakBytes(it.toLong()) },
            )
        }
        if (o.from != null && o.to != null && result.complete) {
            val routes = linkedMapOf<String, Any?>()
            for ((name, f) in listOfNotNull("partitioned" to outFile, onePassFile?.let { "onePass" to it })) {
                val r = TileRouter(TiledGraph(listOf(GraphTileFile.open(f.readBytes())))).route(o.from.first, o.from.second, o.to.first, o.to.second, o.mode, o.snap, "Route")
                routes[name] = routeJson(r)
            }
            if (routes.size == 2) routes["sameRoute"] = (routes["partitioned"] as Map<*, *>)["pointsList"] == (routes["onePass"] as Map<*, *>)["pointsList"]
            routes.values.forEach { (it as? MutableMap<*, *>)?.remove("pointsList") }
            report["route"] = routes
        }
        if (o.measure && result.complete) report["measure"] = measure(o, src, sampler, demFp, builtAt, dir, reps)
        if (o.pieces && result.complete) report["pieces"] = RoutePiecesReport.run(o, src, demFile, outFile, dir) // T577
        if (src.kind == "area") report["fetchedTiles"] = src.fetched()
        report["wallMs"] = (System.nanoTime() - t0) / 1_000_000
        cmd.say(prettyJson(report))
    }

    private fun routeJson(r: RouteResult): MutableMap<String, Any?> = when (r) {
        is RouteResult.Failed -> linkedMapOf("failure" to r.json())
        is RouteResult.Found -> {
            val p = r.plan
            linkedMapOf(
                "distanceM" to Math.round(p.distanceM * 10) / 10.0, "ascentM" to p.ascentM?.let { Math.round(it * 10) / 10.0 },
                "timeS" to Math.round(p.timeS), "points" to p.route.points.size, "edges" to p.edges, "expanded" to p.expanded,
                "via" to p.via.map { it.first }, "pointsList" to p.route.points.map { listOf(it.lat, it.lon) },
            )
        }
    }

    private fun partBox(x: Int, y: Int): List<Double> {
        val z = PartitionedGraphBuild.ZOOM
        fun r(v: Double) = Math.round(v * 1e5) / 1e5
        return listOf(r(io.github.jasondorjeshort.dystopo.geo.WebMercator.xToLon(x.toDouble(), z)), r(io.github.jasondorjeshort.dystopo.geo.WebMercator.yToLat(y + 1.0, z)),
            r(io.github.jasondorjeshort.dystopo.geo.WebMercator.xToLon(x + 1.0, z)), r(io.github.jasondorjeshort.dystopo.geo.WebMercator.yToLat(y.toDouble(), z)))
    }

    private fun source(o: Options, demFp: String, builtAt: Long): Source {
        val pack = o.pack
        if (pack != null) {
            if (o.area != null || o.bbox != null) throw UsageError("--pack or --area/--bbox, not both")
            val reader = RouteGraphs.reader(pack)
            val h = reader.header
            val z = minOf(h.maxZoom, RoutingGraphBuilder.MAX_ZOOM)
            val metadata = runCatching { reader.metadata() }.getOrDefault(emptyMap())
            val omt = io.github.jasondorjeshort.dystopo.packs.PackPrecedence.vectorProfile(metadata) == io.github.jasondorjeshort.dystopo.packs.VectorProfile.OPENMAPTILES
            val ids = RoutingGraphBuilder.tileIdsAt(reader, z)
            val source = GraphSource(pack.name, RoutingGraphBuilder.fingerprint(h), demFp, z, builtAt, drive = RoutingGraphBuilder.driveCapable(metadata))
            val label = PackNames.parse(pack.name)?.pack ?: pack.nameWithoutExtension
            return Source(
                label, "pack", z, ids, (h.minLat + h.maxLat) / 2, source, omt, { tz, tx, ty -> reader.tile(tz, tx, ty) },
                { zz -> RoutingGraphBuilder.tileIdsAt(reader, zz) },
                linkedMapOf("kind" to "pack", "file" to pack.path, "archiveBytes" to pack.length(), "zoom" to z, "tiles" to ids.size, "openMapTiles" to omt),
                io.github.jasondorjeshort.dystopo.geo.BoundingBox(h.minLon, h.minLat, h.maxLon, h.maxLat),
            )
        }
        val (name, box) = Areas.resolve(o.area, o.bbox)
        val label = name ?: "bbox"
        o.tilesDir?.let { return folderSource(it, label, box, demFp, builtAt) } // T577
        val live = LiveTiles(emptyList(), emptyList(), tileCacheRoot = LiveTiles.tileCacheFromEnv())
        val fetched = java.util.concurrent.atomic.AtomicInteger()
        fun read(tz: Int, tx: Int, ty: Int): ByteArray? = live.openFreeMap(tz, tx, ty).also { if (!it.cached) fetched.incrementAndGet() }.bytes.takeIf { it.isNotEmpty() }
        fun boxIds(z: Int): List<Long> {
            val out = ArrayList<Long>()
            for (t in io.github.jasondorjeshort.dystopo.geo.WebMercator.tilesCovering(box, z)) out += io.github.jasondorjeshort.dystopo.pmtiles.TileIds.fromZxy(t.z, t.x, t.y)
            return out
        }
        val z = 14
        val all = boxIds(z)
        val ids = all.filter { id -> val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(id); read(t.z, t.x, t.y) != null }
        val fetchedZ14 = fetched.get()
        val bytes = ids.sumOf { id -> val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(id); read(t.z, t.x, t.y)?.size?.toLong() ?: 0L }
        val fp = "devtool-area:$label:${live.osmVersion()}"
        return Source(
            label, "area", z, ids, (box.south + box.north) / 2, GraphSource("area-$label", fp, demFp, z, builtAt, drive = true), true, ::read,
            { zz -> boxIds(zz).filter { id -> val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(id); read(t.z, t.x, t.y) != null } },
            linkedMapOf(
                "kind" to "area", "area" to label, "bbox" to listOf(box.west, box.south, box.east, box.north), "zoom" to z, "tilesInBox" to all.size,
                "tiles" to ids.size, "tileBytes" to bytes, "fetchedZ14" to fetchedZ14, "openFreeMapBuild" to live.osmVersion(),
            ),
            box,
            { fetched.get() },
        )
    }

    /** T577: the z14 tiles of [box] that [dir] has (`<z>/<x>/<y>.pbf`): nothing is fetched. */
    private fun folderSource(dir: File, label: String, box: io.github.jasondorjeshort.dystopo.geo.BoundingBox, demFp: String, builtAt: Long): Source {
        fun file(z: Int, x: Int, y: Int) = File(dir, "$z/$x/$y.pbf")
        fun ids(z: Int): List<Long> = io.github.jasondorjeshort.dystopo.geo.WebMercator.tilesCovering(box, z).filter { file(it.z, it.x, it.y).length() > 0 }
            .map { io.github.jasondorjeshort.dystopo.pmtiles.TileIds.fromZxy(it.z, it.x, it.y) }.sorted()
        val here = ids(14)
        if (here.isEmpty()) throw UsageError("no z14 tile of the box in $dir")
        return Source(
            label, "folder", 14, here, (box.south + box.north) / 2, GraphSource("area-$label", "devtool-folder:$label:${dir.name}", demFp, 14, builtAt, drive = true), true,
            { z, x, y -> file(z, x, y).takeIf { it.length() > 0 }?.readBytes() }, ::ids,
            linkedMapOf("kind" to "folder", "area" to label, "bbox" to listOf(box.west, box.south, box.east, box.north), "zoom" to 14, "tiles" to here.size, "dir" to dir.path),
            box,
        )
    }

    /** `--measure`: the partitions built alone, their borders, the z13 seam, approxBytes and the settle counts. */
    private fun measure(
        o: Options, src: Source, sampler: io.github.jasondorjeshort.dystopo.routing.ElevationSampler?, demFp: String, builtAt: Long, dir: File,
        oneBuild: List<PartitionedGraphBuild.PartReport>,
    ): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        val parts = PartitionedGraphBuild.partitions(src.z, src.ids)
        val partsDir = File(dir, "parts").also { it.mkdirs() }
        val build = PartitionedGraphBuild(sampler, demFp, { System.nanoTime() / 1_000_000 })
        val tb = System.nanoTime()
        val pieces = parts.map { p ->
            build.partition(src.z, p.x, p.y, p.ids, "part-${p.x}-${p.y}", "${src.source.fingerprint}:${p.x}/${p.y}", builtAt, src.openMapTiles, src.source.drive, read = src.read)
                .also { File(partsDir, "${it.x}-${it.y}-graph.idx").writeBytes(it.file) }
        }
        val alone = pieces.mapNotNull { pc -> pc.tile?.let { pc to it.graph } }
        val densestAlone = alone.maxByOrNull { it.second.nodeCount }?.let { (pc, g) -> g.adjStart; g.nearest(0.0, 0.0, 1.0); linkedMapOf("x" to pc.x, "y" to pc.y, "nodes" to g.nodeCount, "edges" to g.edgeCount, "fileBytes" to pc.file.size, "approxBytes" to g.approxBytes(), "buildMs" to pc.buildMs) }
        out["alone"] = linkedMapOf(
            "dir" to partsDir.path, "partitions" to pieces.size, "withEdges" to alone.size, "buildMs" to (System.nanoTime() - tb) / 1_000_000,
            "fileBytes" to pieces.sumOf { it.file.size.toLong() }, "spilledEdges" to pieces.sumOf { it.spilledEdges }, "densest" to densestAlone,
        )
        out["twins"] = PartitionedGraphBuild.twinStats(alone.map { (pc, g) -> g to setOf(RoutingGraphBuilder.tileKey(pc.x, pc.y)) }, PartitionedGraphBuild.ZOOM).json() +
            ("note" to "every node on a border between two partitions built alone, against the other partition's nodes of its level")
        val densest = oneBuild.maxByOrNull { it.inputVertices }
        out["approxBytes"] = linkedMapOf(
            "densestPartition" to densest?.let { listOf(it.x, it.y) }, "densest" to densest?.approxBytes, "max" to oneBuild.maxOfOrNull { it.approxBytes },
            "allPartitions" to oneBuild.sumOf { it.approxBytes }, "note" to "RoutingGraph.approxBytes with its adjacency and nearest-edge grid derived, as GraphTileCache counts a loaded piece",
        )
        // The seam: rule (iii) with each partition's western half held at z14 and the rest of it from z13.
        val ids13 = src.idsAt(13)
        val by13 = ids13.groupBy { val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(it); (t.x shr 2).toLong() shl 32 or (t.y shr 2).toLong() }
        val order = parts.sortedByDescending { p -> oneBuild.firstOrNull { it.x == p.x && it.y == p.y }?.inputVertices ?: 0 }
        val seam = io.github.jasondorjeshort.dystopo.routing.TwinStats()
        var seamParts = 0
        var cutPieces = 0
        for (p in order.take(o.seamSample ?: order.size)) {
            val mid = p.x * 8 + 4
            val held = p.ids.filter { io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(it).x < mid }
            val z13 = by13[(p.x.toLong() shl 32) or p.y.toLong()].orEmpty()
            if (held.isEmpty() || z13.isEmpty() || src.z != 14) continue
            val full = build.partition(14, p.x, p.y, held, "seam-z14-${p.x}-${p.y}", "${src.source.fingerprint}:z14", builtAt, src.openMapTiles, src.source.drive, read = src.read)
            val less = build.cutPiece(p.x, p.y, z13, held.toSet(), "seam-z13-${p.x}-${p.y}", "${src.source.fingerprint}:z13cut", builtAt, src.openMapTiles, src.source.drive, src.read)
            val fg = full.tile?.graph ?: continue
            val lg = less.tile?.graph ?: continue
            val heldKeys = held.mapTo(HashSet()) { val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(it); RoutingGraphBuilder.tileKey(t.x, t.y) }
            val cut = HashSet<Long>()
            for (id in z13) { val t = io.github.jasondorjeshort.dystopo.pmtiles.TileIds.toZxy(id); for (j in 0..1) for (i in 0..1) { val k = RoutingGraphBuilder.tileKey(2 * t.x + i, 2 * t.y + j); if (k !in heldKeys) cut += k } }
            seam += PartitionedGraphBuild.twinStats(listOf(fg to heldKeys, lg to cut), 14)
            seamParts++
            cutPieces++
            if (seamParts == 1) out["seamFirstPartition"] = linkedMapOf("x" to p.x, "y" to p.y, "z14Tiles" to held.size, "z13Tiles" to z13.size, "cutPieceZoom" to GraphTileFile.open(less.file).source.zoom, "cutPieceBytes" to less.file.size)
        }
        out["seam"] = seam.json() + linkedMapOf(
            "noTwinZ14Side" to seam.noneFromFirst, "noTwinZ13Side" to seam.none - seam.noneFromFirst,
            "z13SideNoTwinPer200" to if (seam.borderNodes == 0) null else Math.round((seam.none - seam.noneFromFirst) * 200_000.0 / seam.borderNodes) / 1000.0,
            "partitions" to seamParts, "note" to "each partition's western half held at z14, the rest from its z13 tiles cut to the z14 squares; nodes on the seam against the other piece's; a z14-side node with no twin is mostly a way the z13 tiles leave out, a z13-side one a geometry miss")
        out["settle"] = settle(o, src, pieces)
        return out
    }

    /**
     * Drives at each crow distance on the partitions built alone: from the points of a 7 by 7 grid over the box in eight
     * bearings, taken round-robin (every origin's first bearing, then every origin's second), until [SETTLE_PAIRS] are found;
     * an end in the sea or the backcountry (off the network) or on an island is counted by its failure and skipped.
     */
    private fun settle(o: Options, src: Source, pieces: List<PartitionedGraphBuild.Piece>): Map<String, Any?> {
        val kms = o.settleKm.split(',').mapNotNull { it.trim().toDoubleOrNull() }
        val archives = pieces.filter { it.tile != null }.map { GraphTileFile.open(it.file) }
        if (archives.isEmpty()) return linkedMapOf("skipped" to "no partition with edges")
        val tiles = TiledGraph(archives, io.github.jasondorjeshort.dystopo.routing.GraphTileCache(256L shl 20))
        val b = src.box
        val centres = (0 until 7).flatMap { j -> (0 until 7).map { i -> (b.south + (j + 0.5) * (b.north - b.south) / 7) to (b.west + (i + 0.5) * (b.east - b.west) / 7) } }
        val bearings = listOf(0.0, 90.0, 180.0, 270.0, 45.0, 135.0, 225.0, 315.0)
        val rows = ArrayList<Map<String, Any?>>()
        val table = linkedMapOf<String, Any?>()
        for (km in kms) {
            val nodeCounts = ArrayList<Int>(); val stateCounts = ArrayList<Int>()
            var pairs = 0; var found = 0
            val failures = sortedMapOf<String, Int>()
            for ((bi, bearing) in bearings.withIndex()) for ((ci, c) in centres.withIndex()) {
                if (found >= SETTLE_PAIRS) break
                val (la, lo) = c
                // Each origin's bearings in a turned order, so the round-robin does not take only north first.
                val bearingHere = bearings[(bi + ci) % bearings.size]
                val (la2, lo2) = destination(la, lo, bearingHere, km * 1000)
                if (lo2 < b.west || lo2 > b.east || la2 < b.south || la2 > b.north) continue
                pairs++
                val row = linkedMapOf<String, Any?>("km" to km, "from" to listOf(r5(la), r5(lo)), "to" to listOf(r5(la2), r5(lo2)))
                for ((label, turns) in listOf("node" to false, "drive" to true)) {
                    val router = TileRouter(tiles, maxSettled = o.settleMax, driveTurns = turns)
                    val t0 = System.nanoTime()
                    val r = router.route(la, lo, la2, lo2, TravelMode.DRIVE, SETTLE_SNAP_M, "settle")
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val expanded = when (r) {
                        is RouteResult.Found -> r.plan.expanded
                        is RouteResult.Failed -> (r.details["expanded"] as? Number)?.toInt()
                    }
                    if (label == "node" && r is RouteResult.Failed) failures.merge(r.reason.code, 1, Int::plus)
                    row[label] = linkedMapOf("expanded" to expanded, "found" to (r is RouteResult.Found), "routeKm" to (r as? RouteResult.Found)?.plan?.distanceM?.let { Math.round(it / 100) / 10.0 }, "ms" to ms, "failure" to (r as? RouteResult.Failed)?.reason?.code)
                    if (r is RouteResult.Found) {
                        if (label == "node") { nodeCounts += r.plan.expanded; found++ } else stateCounts += r.plan.expanded
                    } else if (r is RouteResult.Failed && r.reason == io.github.jasondorjeshort.dystopo.routing.RouteFailure.SEARCH_LIMIT) {
                        if (label == "node") nodeCounts += o.settleMax else stateCounts += (o.settleMax * Router.DRIVE_STATES_PER_JUNCTION).toInt()
                    }
                }
                rows += row
            }
            fun stats(l: List<Int>): Map<String, Any?> { val s = l.sorted(); return if (s.isEmpty()) emptyMap() else linkedMapOf("n" to s.size, "min" to s.first(), "median" to s[s.size / 2], "max" to s.last()) }
            table["${km.toInt()}km"] = linkedMapOf(
                "pairs" to pairs, "found" to found, "failures" to failures, "nodeSearchSettled" to stats(nodeCounts), "driveSearchStates" to stats(stateCounts),
                "overPhoneBudget" to nodeCounts.count { it > PHONE_MAX_SETTLED }, "statesOverPhoneBudget" to stateCounts.count { it > PHONE_MAX_SETTLED * Router.DRIVE_STATES_PER_JUNCTION },
            )
        }
        val file = File("out/partitioned-${src.label}-settle.json").absoluteFile
        file.parentFile.mkdirs(); file.writeText(prettyJson(rows))
        return linkedMapOf("phoneMaxSettled" to PHONE_MAX_SETTLED, "phoneMaxStates" to (PHONE_MAX_SETTLED * Router.DRIVE_STATES_PER_JUNCTION).toInt(), "snapM" to SETTLE_SNAP_M, "byDistance" to table, "drivesFile" to file.path, "partitionFiles" to archives.size)
    }

    /** The phone's settle budget (`RoutePlanner.MAX_SETTLED`, proposal 0081). */
    internal const val PHONE_MAX_SETTLED = 600_000
    private const val SETTLE_SNAP_M = 3000.0
    private const val SETTLE_PAIRS = 20

    private fun r5(v: Double) = Math.round(v * 1e5) / 1e5

    internal fun destination(lat: Double, lon: Double, bearingDeg: Double, m: Double): Pair<Double, Double> {
        val d = m / 6_371_000.0
        val b = Math.toRadians(bearingDeg); val p1 = Math.toRadians(lat); val l1 = Math.toRadians(lon)
        val p2 = Math.asin(Math.sin(p1) * Math.cos(d) + Math.cos(p1) * Math.sin(d) * Math.cos(b))
        val l2 = l1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(p1), Math.cos(d) - Math.sin(p1) * Math.sin(p2))
        return Math.toDegrees(p2) to Math.toDegrees(l2)
    }

    private fun prettyJson(value: Any?): String = reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(value)))
}

// T577
/**
 * `route --partitioned --pieces`: the ground as routing pieces (ADR 0089 item 11). Every z11 block's piece is built from its own
 * tiles and z13 heights ([PartitionedGraphBuild.partition], [PartitionedGraphBuild.ownHeights]), its fingerprint their [PieceKey],
 * into `pieces/<x>-<y>.idx`, then read back through [PieceFile] (each read opens and closes the file). The same routes are
 * planned on the pieces and on the one graph of the same tiles: from the points of a 7 by 7 grid over the box in eight
 * bearings at a few distances, on foot, by bike and by car.
 */
internal object RoutePiecesReport {
    private class OnFile(val file: File, val opens: java.util.concurrent.atomic.AtomicInteger) {
        fun read(offset: Long, length: Int): ByteArray {
            opens.incrementAndGet()
            return java.io.RandomAccessFile(file, "r").use { f ->
                val n = minOf(length.toLong(), f.length() - offset).coerceAtLeast(0).toInt()
                f.seek(offset); ByteArray(n).also { f.readFully(it) }
            }
        }
    }

    fun run(o: PartitionedRoute.Options, src: PartitionedRoute.Source, demFile: File?, oneGraph: File, dir: File): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        val hashes = HashMap<Long, ByteArray>()
        var bytes = 0L; var nanos = 0L; var slowest = 0L
        fun hash(layer: BlockLayer, b: ByteArray): ByteArray {
            val t = System.nanoTime()
            return TileHash.of(layer, b).also { val d = System.nanoTime() - t; nanos += d; slowest = maxOf(slowest, d); bytes += b.size }
        }
        fun hashJson(n: Int) = linkedMapOf("tiles" to n, "bytes" to bytes, "ms" to nanos / 1_000_000, "slowestMs" to slowest / 1000 / 1000.0).also { bytes = 0; nanos = 0; slowest = 0 }
        for (id in src.ids) { val t = TileIds.toZxy(id); src.read(t.z, t.x, t.y)?.let { hashes[id] = hash(BlockLayer.MAP, it) } }
        out["mapHashes"] = hashJson(hashes.size)
        o.againstTiles?.let { out["against"] = against(it, src, hashes) }

        val dem = demFile?.let { RouteGraphs.reader(it) }
        val heightZoom = dem?.let { minOf(it.header.maxZoom, PieceKey.MAX_HEIGHT_ZOOM) } ?: PieceKey.MAX_HEIGHT_ZOOM
        val parts = PartitionedGraphBuild.partitions(src.z, src.ids)
        val piecesDir = File(dir, "pieces").also { d -> d.mkdirs(); d.listFiles { f -> f.name.endsWith(".idx") }?.forEach { it.delete() } }
        var heightTiles = 0
        var buildNanos = 0L
        val keys = ArrayList<Map<String, Any?>>()
        val built = parts.map { p ->
            val heights = HashMap<Pair<Int, Int>, ByteArray>()
            if (dem != null) for ((x, y) in PieceKey.tiles(p.x, p.y, heightZoom)) dem.tile(heightZoom, x, y)?.let { heights[x to y] = it }
            val heightHashes = heights.mapValues { (_, b) -> hash(BlockLayer.ELEVATION, b) }
            heightTiles += heights.size
            val key = PieceKey.of(p.x, p.y, src.z, { x, y -> hashes[TileIds.fromZxy(src.z, x, y)] }, heightZoom, { x, y -> heightHashes[x to y] }, src.openMapTiles, src.source.drive)
            if (keys.size < 4) keys += linkedMapOf("x" to p.x, "y" to p.y, "key" to key)
            val t = System.nanoTime()
            val sampler = if (heights.isEmpty()) null else PartitionedGraphBuild.ownHeights(p.x, p.y, heightZoom, demDecoder) { _, x, y -> heights[x to y] }
            PartitionedGraphBuild(sampler).partition(src.z, p.x, p.y, p.ids, "piece-${p.x}-${p.y}", key, 0L, src.openMapTiles, src.source.drive, read = src.read)
                .also { pc -> buildNanos += System.nanoTime() - t; File(piecesDir, "${p.x}-${p.y}.idx").writeBytes(pc.file) }
        }
        out["heightHashes"] = hashJson(heightTiles) + ("zoom" to heightZoom)
        out["built"] = linkedMapOf("dir" to piecesDir.path, "pieces" to built.size, "withRoads" to built.count { it.tile != null }, "fileBytes" to built.sumOf { it.file.size.toLong() }, "buildMs" to buildNanos / 1_000_000, "firstKeys" to keys)
        out["borders"] = PartitionedGraphBuild.twinStats(built.mapNotNull { pc -> pc.tile?.let { it.graph to setOf(RoutingGraphBuilder.tileKey(pc.x, pc.y)) } }, PartitionedGraphBuild.ZOOM).json()

        val opens = java.util.concurrent.atomic.AtomicInteger()
        val files = built.map { pc -> val f = OnFile(File(piecesDir, "${pc.x}-${pc.y}.idx"), opens); PieceFile(pc.x, pc.y, f::read) }
        val t = System.nanoTime()
        val pieces = TiledGraph(emptyList(), GraphTileCache(256L shl 20), files)
        val indexMicros = (System.nanoTime() - t) / 1000
        val one = TiledGraph(listOf(GraphTileFile.open(oneGraph.readBytes())), GraphTileCache(256L shl 20))
        val inOne = joins(one, parts.map { it.x to it.y })
        val inPieces = joins(pieces, parts.map { it.x to it.y })
        val onlyPieces = inPieces.filter { j -> inOne.none { it.matches(j) } }
        val onlyOne = inOne.filter { j -> inPieces.none { it.matches(j) } }
        out["joins"] = linkedMapOf(
            "oneGraph" to inOne.size, "pieces" to inPieces.size, "onlyPieces" to onlyPieces.size, "onlyOneGraph" to onlyOne.size,
            "onlyPiecesAt" to onlyPieces.take(MAX_JOINS).map { it.json() }, "onlyOneGraphAt" to onlyOne.take(MAX_JOINS).map { it.json() },
        )
        val near = nearJoins(pieces, parts.map { it.x to it.y }, onlyPieces)
        out["nearJoins"] = near.groupingBy { it.kind() }.eachCount().toSortedMap() + linkedMapOf("pairs" to near.size, "refused" to near.count { !it.joined }, "refusedAt" to near.filter { !it.joined }.take(MAX_JOINS).map { it.json() })
        File(dir, "near-joins.json").writeText(MiniJson.encode(near.map { it.json() }))
        val lines = ArrayList<Map<String, Any?>>()
        out["routes"] = listOf(TravelMode.HIKE, TravelMode.BIKE, TravelMode.DRIVE).associate { it.name.lowercase() to compare(it, src, one, pieces, onlyPieces, onlyOne, lines) }
        File(dir, "differing-routes.json").writeText(MiniJson.encode(lines))
        out["files"] = linkedMapOf("indexMicros" to indexMicros, "reads" to opens.get(), "unreadable" to files.mapNotNull { it.error })
        return out
    }

    private fun against(dir: File, src: PartitionedRoute.Source, hashes: Map<Long, ByteArray>): Map<String, Any?> {
        var both = 0; var bytes = 0; var content = 0
        for ((id, h) in hashes) {
            val t = TileIds.toZxy(id)
            val other = File(dir, "${t.z}/${t.x}/${t.y}.pbf").takeIf { it.length() > 0 }?.readBytes() ?: continue
            both++
            if (!other.contentEquals(src.read(t.z, t.x, t.y)!!)) bytes++
            if (TileHash.same(TileHash.map(other), h) != true) content++
        }
        return linkedMapOf("dir" to dir.path, "tilesInBoth" to both, "bytesDiffer" to bytes, "contentDiffers" to content)
    }

    /** Two nodes in neighbouring blocks the router steps between: where each lies, how far apart, and the ways that meet there. */
    private class Join(val lat: Double, val lon: Double, val lat2: Double, val lon2: Double, val level: Int, val ways: String, val ways2: String) {
        fun matches(o: Join) = level == o.level && metres(lat, lon, o.lat, o.lon) <= RoutingGraphBuilder.BORDER_JOIN_M && metres(lat2, lon2, o.lat2, o.lon2) <= RoutingGraphBuilder.BORDER_JOIN_M
        fun near(points: List<io.github.jasondorjeshort.dystopo.model.RoutePoint>) = points.any { metres(it.lat, it.lon, lat, lon) <= RoutingGraphBuilder.BORDER_JOIN_M }
        fun json() = linkedMapOf("at" to listOf(lat, lon), "apartM" to Math.round(metres(lat, lon, lat2, lon2) * 1000) / 1000.0, "level" to level, "ways" to ways, "across" to ways2)
    }

    private fun metres(a: Double, b: Double, c: Double, d: Double) = io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(a, b, c, d)

    /** Every step the router may take from a block into the one beside it (east, west, south, north), each way counted. */
    private fun joins(g: TiledGraph, blocks: List<Pair<Int, Int>>): List<Join> {
        val out = ArrayList<Join>()
        fun ways(h: RoutingGraph, n: Int) = (0 until h.edgeCount).filter { h.edgeFrom[it] == n || h.edgeTo[it] == n }.joinToString { "${h.wayClass(it).name.lowercase()} ${h.name(it) ?: "-"}" }
        for ((x, y) in blocks) for ((x2, y2) in listOf(x + 1 to y, x - 1 to y, x to y + 1, x to y - 1)) {
            val p = g.pieces(x, y).firstOrNull() ?: continue
            val q = g.pieces(x2, y2).firstOrNull() ?: continue
            for (n in 0 until p.graph.nodeCount) {
                if (!p.boundary[n]) continue
                val level = p.graph.nodeLevel[n].toInt()
                val m = q.twinOf(p, n)
                if (m >= 0) out += Join(p.graph.nodeLat[n] / 1e6, p.graph.nodeLon[n] / 1e6, q.graph.nodeLat[m] / 1e6, q.graph.nodeLon[m] / 1e6, level, ways(p.graph, n), ways(q.graph, m))
            }
        }
        return out
    }

    /** One pair of nodes in blocks [a] and [b] within [GraphPieces.JOIN_M] but not at one place: how far each lies from the blocks' shared border, and its ways. */
    private class Near(val a: Pair<Int, Int>, val b: Pair<Int, Int>, val at: List<Double>, val at2: List<Double>, val level: Int, val ways: List<String>, val ways2: List<String>, val only: Boolean, val joined: Boolean) {
        private fun off(p: List<Double>): Double {
            val m = WebMercator.EARTH_CIRCUMFERENCE_M * Math.cos(Math.toRadians(p[0])) / 2048
            val dx = if (a.first == b.first) 0.0 else Math.abs(WebMercator.lonToX(p[1], 11) - maxOf(a.first, b.first))
            val dy = if (a.second == b.second) 0.0 else Math.abs(WebMercator.latToY(p[0], 11) - maxOf(a.second, b.second))
            return maxOf(dx, dy) * m
        }
        val offM = off(at); val offM2 = off(at2)
        fun kind() = (if (offM <= 0.5 && offM2 <= 0.5) "onBorder" else "offBorder") + (if (ways.any { it in ways2 }) "SameWay" else "OtherWay")
        fun json() = linkedMapOf("a" to a.toList(), "b" to b.toList(), "at" to at, "at2" to at2, "apartM" to metres(at[0], at[1], at2[0], at2[1]), "offM" to offM, "offM2" to offM2, "level" to level, "ways" to ways, "ways2" to ways2, "kind" to kind(), "onlyPieces" to only, "joined" to joined)
    }

    /** Every pair of nodes of neighbouring blocks, corners too, within 2 m and one level, the nearest of each, each pair once; [Near.joined] when the router steps between them. */
    private fun nearJoins(g: TiledGraph, blocks: List<Pair<Int, Int>>, onlyPieces: List<Join>): List<Near> {
        val out = LinkedHashMap<List<Any>, Near>()
        fun ways(h: RoutingGraph, n: Int) = (h.adjStart[n] until h.adjStart[n + 1]).map { h.adjEdge[it] shr 1 }.map { "${h.wayClass(it).name.lowercase()} ${h.name(it) ?: "-"}" }
        for ((x, y) in blocks) for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val a = x to y; val b = x + dx to y + dy
            val p = g.pieces(x, y).firstOrNull() ?: continue
            val q = g.pieces(b.first, b.second).firstOrNull() ?: continue
            for (n in 0 until p.graph.nodeCount) {
                if (!p.boundary[n]) continue
                val level = p.graph.nodeLevel[n].toInt()
                val lon = p.graph.nodeLon[n]; val lat = p.graph.nodeLat[n]
                if (q.twin(lon, lat, false, level) >= 0) continue
                val m = q.twin(lon, lat, true, level)
                if (m < 0) continue
                val forward = a.second < b.second || a.second == b.second && a.first < b.first
                val key = if (forward) listOf(a, n, b, m) else listOf(b, m, a, n)
                if (key in out) continue
                val at = listOf(lat / 1e6, lon / 1e6); val at2 = listOf(q.graph.nodeLat[m] / 1e6, q.graph.nodeLon[m] / 1e6)
                out[key] = Near(a, b, at, at2, level, ways(p.graph, n), ways(q.graph, m), onlyPieces.any { it.lat == at[0] && it.lon == at[1] && it.lat2 == at2[0] && it.lon2 == at2[1] || it.lat == at2[0] && it.lon == at2[1] && it.lat2 == at[0] && it.lon2 == at[1] }, q.twinOf(p, n) == m)
            }
        }
        return out.values.toList()
    }

    private fun compare(mode: TravelMode, src: PartitionedRoute.Source, one: TiledGraph, pieces: TiledGraph, onlyPieces: List<Join>, onlyOne: List<Join>, lines: MutableList<Map<String, Any?>>): Map<String, Any?> {
        val b = src.box
        var asked = 0; var both = 0; var neither = 0; var acrossBlocks = 0
        var worstM = 0.0; var worstShare = 0.0; var worstAscentM = 0.0; var worstTimeS = 0.0
        val differ = ArrayList<Map<String, Any?>>()
        for (km in DISTANCES_KM) for (j in 0 until 7) for (i in 0 until 7) for (bearing in 0 until 8) {
            val la = b.south + (j + 0.5) * (b.north - b.south) / 7; val lo = b.west + (i + 0.5) * (b.east - b.west) / 7
            val (la2, lo2) = PartitionedRoute.destination(la, lo, bearing * 45.0, km * 1000)
            if (lo2 !in b.west..b.east || la2 !in b.south..b.north) continue
            fun plan(g: TiledGraph) = TileRouter(g, maxSettled = PartitionedRoute.PHONE_MAX_SETTLED).route(la, lo, la2, lo2, mode, SNAP_M, "pieces")
            val x = plan(one); val y = plan(pieces)
            asked++
            if (x is RouteResult.Failed && y is RouteResult.Failed) { neither++; continue }
            val a = (x as? RouteResult.Found)?.plan; val p = (y as? RouteResult.Found)?.plan
            val apart = if (a != null && p != null) Math.abs(a.distanceM - p.distanceM) else null
            if (a != null && p != null && apart != null) {
                both++
                if (p.route.points.map { q -> WebMercator.lonToX(q.lon, 11).toInt() to WebMercator.latToY(q.lat, 11).toInt() }.distinct().size > 1) acrossBlocks++
                worstM = maxOf(worstM, apart); worstShare = maxOf(worstShare, apart / maxOf(1.0, a.distanceM)); worstTimeS = maxOf(worstTimeS, Math.abs(a.timeS - p.timeS))
                worstAscentM = maxOf(worstAscentM, Math.abs((a.ascentM ?: 0.0) - (p.ascentM ?: 0.0)))
            }
            if (apart == null || apart > SAME_M) lines += linkedMapOf(
                "mode" to mode.name.lowercase(), "from" to listOf(la, lo), "to" to listOf(la2, lo2), "oneGraphM" to a?.distanceM, "piecesM" to p?.distanceM,
                "oneGraph" to a?.route?.points?.map { listOf(it.lat, it.lon) }, "pieces" to p?.route?.points?.map { listOf(it.lat, it.lon) },
            )
            if (apart == null || apart > SAME_M) differ += linkedMapOf(
                "from" to listOf(la, lo), "to" to listOf(la2, lo2), "oneGraphM" to a?.distanceM, "piecesM" to p?.distanceM, "oneGraphTimeS" to a?.timeS, "piecesTimeS" to p?.timeS,
                "failure" to ((x as? RouteResult.Failed) ?: (y as? RouteResult.Failed))?.json(),
                "partAt" to if (a == null || p == null) null else a.route.points.firstOrNull { q -> p.route.points.none { metres(it.lat, it.lon, q.lat, q.lon) <= RoutingGraphBuilder.BORDER_JOIN_M } }?.let { listOf(it.lat, it.lon) },
                "ascentM" to listOf(a?.ascentM, p?.ascentM),
                "joinsOnlyPiecesUsed" to p?.let { r -> onlyPieces.filter { it.near(r.route.points) }.map { listOf(it.lat, it.lon) } },
                "joinsOnlyOneGraphUsed" to a?.let { r -> onlyOne.filter { it.near(r.route.points) }.map { listOf(it.lat, it.lon) } },
            )
        }
        return linkedMapOf(
            "asked" to asked, "found" to both, "acrossBlocks" to acrossBlocks, "foundOnNeither" to neither, "differ" to differ.size, "sameWithinM" to SAME_M,
            "worst" to linkedMapOf("distanceM" to worstM, "share" to worstShare, "ascentM" to worstAscentM, "timeS" to worstTimeS), "differing" to differ.take(10),
        )
    }

    private val DISTANCES_KM = listOf(2.0, 6.0, 15.0, 30.0)
    private const val SNAP_M = 1000.0
    /** Two routes this close in length are one: each join between pieces may add up to [GraphPieces.CUT_JOIN_M]. */
    private const val SAME_M = 10.0
    private const val MAX_JOINS = 40
}
// end T577

/**
 * T456: [GraphStaging] in a file: each record framed by its length and CRC-32; opening drops a torn last record (a build
 * killed while writing it), so the build resumes after the last whole one.
 */
internal class FileGraphStaging(private val file: File) : io.github.jasondorjeshort.dystopo.routing.GraphStaging, AutoCloseable {
    private val raf = java.io.RandomAccessFile(file.apply { absoluteFile.parentFile?.mkdirs() }, "rw")
    private val offsets = ArrayList<Long>()
    private val lengths = ArrayList<Int>()
    /** Bytes dropped from a torn tail when it opened. */
    var dropped = 0L
        private set

    init {
        var pos = 0L
        val end = raf.length()
        while (pos + 8 <= end) {
            raf.seek(pos)
            val len = raf.readInt()
            val crc = raf.readInt()
            if (len < 0 || pos + 8 + len > end) break
            val b = ByteArray(len).also { raf.readFully(it) }
            if (crc32(b) != crc) break
            offsets += pos + 8; lengths += len
            pos += 8 + len
        }
        dropped = end - pos
        if (dropped > 0) raf.setLength(pos)
    }

    override val size: Int get() = offsets.size
    override fun record(index: Int): ByteArray { raf.seek(offsets[index]); return ByteArray(lengths[index]).also { raf.readFully(it) } }
    override fun append(record: ByteArray) {
        val pos = raf.length()
        raf.seek(pos)
        raf.writeInt(record.size); raf.writeInt(crc32(record)); raf.write(record)
        raf.fd.sync()
        offsets += pos + 8; lengths += record.size
    }
    override fun clear() { raf.setLength(0); offsets.clear(); lengths.clear() }
    override fun close() = raf.close()

    private fun crc32(b: ByteArray): Int = java.util.zip.CRC32().apply { update(b) }.value.toInt()
}
// end T456

// T504: `route --loop`'s colours (Okabe-Ito blue, vermillion, green: told apart with the common colour-vision deficiencies) and
// the search's bytes a node (TileRouter's SEARCH_BYTES_PER_NODE) for the phone's figure.
private val LOOP_COLOURS = listOf(java.awt.Color(0x00, 0x72, 0xb2), java.awt.Color(0xd5, 0x5e, 0x00), java.awt.Color(0x00, 0x9e, 0x73))
private const val SEARCH_BYTES_PER_NODE = 42L
// end T504
