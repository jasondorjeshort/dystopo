package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import kotlinx.serialization.json.Json
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream

class Devtool : CliktCommand(name = "devtool") {
    override fun help(context: Context) =
        "Developer tool for Dystopo: runs shared-core features from the command line and prints JSON reports."

    override fun run() = Unit
}

/**
 * Reports are UTF-8 ("Â©" in attributions, names in any script) whatever the platform charset: on Windows
 * the JVM otherwise encodes redirected stdout in the ANSI code page (cp1252), which agents then fail to parse.
 */
fun useUtf8Output() {
    System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8))
    System.setErr(PrintStream(FileOutputStream(FileDescriptor.err), true, Charsets.UTF_8))
}

fun main(args: Array<String>) = useUtf8Output().let { Devtool() }
    .subcommands(AreasCommand(), AreaPlanCommand(), RenderCommand(), CompareCommand(), MvtCommand(), PmtilesCommand(), TilesCommand(), SourcesCommand(), TourCommand(), GpxCommand(), ServeCommand(), SearchCommand(), ContoursCommand(), SpriteCommand(), SyncSimCommand(), SyncCommand(), RouteCommand(), NavCommand(), BordersCommand(), CountriesCommand(), CacheReplayCommand())
    // T165: streams from the DEM.
    .subcommands(DrainageCommand())
    // T167: the printed map sheet.
    .subcommands(PrintCommand())
    // T166: the terrain-matched position measurement.
    .subcommands(TerrainFixCommand())
    // T160: the live readout replayed over a GPX.
    .subcommands(ReadoutCommand())
    // T174: the drainage layer written into an outdoors pack.
    .subcommands(DrainagePackCommand())
    // T164: the pace fitted to a directory of tracks.
    .subcommands(PaceFitCommand())
    // T179: water along a route, and its truth table against NHD.
    .subcommands(WaterCommand())
    // T181: sun and shade on the terrain, and the point answer.
    .subcommands(ShadeCommand())
    // T182: what can I see from here, the viewshed and the peaks in view.
    .subcommands(ViewshedCommand())
    // T322: the Panorama view's first pass, the layered skylines through a lens with the peak names.
    .subcommands(PanoramaCommand())
    .subcommands(SkyNamesCommand()) // T514
    // T195: a route's terrain, steep ground, the sides it faces and ridges.
    .subcommands(ExposureCommand())
    // end T195
    // T211: an attestation chain judged by the attested-identity policy (ADR 0051).
    .subcommands(AttestCommand())
    // end T211
    // T208: the controls document (ADR 0053), tools/demo/controls.json from the shared registry.
    .subcommands(ControlsCommand())
    // end T208
    // T213: where tracks leave the mapped trails.
    .subcommands(DivergenceCommand())
    // end T213
    // T258: the diagnostic dumps read together, growth per figure and the starts' medians.
    .subcommands(DumpScanCommand())
    // end T258
    // T311: the Flights layer's route table and the layer on the replay (or one live poll).
    .subcommands(AircraftRoutesCommand(), AircraftCommand())
    // end T311
    // T442: a region cut from a planet archive, planned from its directories; the seam step with a perimeter bias.
    .subcommands(PlanetCutCommand(), SeamBiasCommand())
    // end T442
    // T444: the pure want (ADR 0079 items 1 to 4): parse a store, migrate a folder of area records, the union timed.
    .subcommands(WantsCommand())
    // end T444
    // T436: layer B's fitness survey (ADR 0073 task 5), judged by tools/roads-fitness.py.
    .subcommands(RoadsSurveyCommand())
    // end T436
    // T420: spike, the roads draped over the Panorama's terrain (proposal 0080's measurements).
    .subcommands(PanoramaRoadsSpikeCommand())
    // end T420
    // T446: the elevation footprints, z10 masks built from each provider's catalogue (ADR 0079 item 8).
    .subcommands(FootprintsCommand())
    // end T446
    // T531: the view location at a chosen point (ADR 0085), offline.
    .subcommands(ViewLocationCommand())
    // end T531
    // T563: what an area wants of the block grid (ADR 0089).
    .subcommands(BlocksCommand())
    // end T563
    .main(args)
